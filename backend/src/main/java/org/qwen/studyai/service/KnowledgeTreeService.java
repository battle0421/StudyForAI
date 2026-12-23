package org.qwen.studyai.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.qwen.studyai.dto.ChatMessage;
import org.qwen.studyai.dto.KnowledgeRequest;
import org.qwen.studyai.repository.KnowledgeTreeRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 教材知识树服务：按登录学生 + 地区/城市/年级/学期/学科/版本生成「章 → 节 → 知识点」三级知识树，
 * 每个学生拥有独立的知识树数据，且同一学期同一学科只保留一棵（重新生成时覆盖）。
 * 采用两阶段生成：先让 AI 梳理整册目录骨架，再按章并行填充详细知识点，
 * 通过 SSE 向前端推送实时进度，生成结果按学生与选择条件写入 Redis 与 MySQL。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeTreeService {

    private static final String JSON_SYSTEM_PROMPT = """
            你是一位资深中小学教材研究专家，精通全国各地、各版本教材的目录结构与知识点体系。
            当问题涉及最新教材、年份或版本时，必须先使用联网搜索核对，再依据搜索结果输出。
            你只输出严格合法的 JSON：不输出任何解释、前后缀文字或 Markdown 代码块，
            字符串内不要出现未转义的引号与换行。
            """;

    private final AiChatService chatService;
    private final AiProviderManager providerManager;
    private final ObjectMapper objectMapper;
    private final ExecutorService aiExecutor;
    private final KnowledgeTreeRepository knowledgeTreeRepository;
    private final KnowledgeNodeService knowledgeNodeService;
    private final StringRedisTemplate redisTemplate;

    @Value("${studyai.knowledge-tree.redis-key-prefix:studyai:knowledge-tree:}")
    private String redisKeyPrefix;

    @Value("${studyai.knowledge-tree.redis-ttl:30d}")
    private Duration redisTtl;

    /** 按教材维度串行生成，避免同一份知识树被并发重复请求 AI */
    private final Map<String, Object> generationLocks = new ConcurrentHashMap<>();

    private record CachedTree(JsonNode tree, String source) {}

    /** 教材年份：未传时按最新版处理 */
    private String yearOf(KnowledgeRequest req) {
        return normalize(req.year(), "最新版");
    }

    private String normalize(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private KnowledgeRequest normalizeRequest(KnowledgeRequest req) {
        return new KnowledgeRequest(
                req.provider(),
                normalize(req.region(), "全国通用"),
                normalize(req.city(), "不限"),
                normalize(req.grade(), "未指定"),
                normalize(req.semester(), "未指定"),
                normalize(req.subject(), "未指定"),
                normalize(req.edition(), "未指定"),
                yearOf(req),
                req.refresh());
    }

    /** 缓存唯一维度：学生 + 年级 + 学期 + 学科（同学生同学期同学科只保留一棵知识树） */
    private String dimensionKey(long studentId, KnowledgeRequest req) {
        return String.join("|", "u" + studentId, req.grade(), req.semester(), req.subject());
    }

    /** Redis Key 按学生分命名空间，便于按学生前缀批量清理 */
    private String redisKey(long studentId, String dimensionKey) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(dimensionKey.getBytes(StandardCharsets.UTF_8));
            return redisKeyPrefix + studentId + ":" + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("无法生成知识树缓存 Key", e);
        }
    }

    /** 生成知识树（SSE），事件：stage / progress / done / error */
    public SseEmitter generate(KnowledgeRequest request, long studentId) {
        KnowledgeRequest req = normalizeRequest(request);
        String providerName = providerManager.resolveName(req.provider());
        String dimensionKey = dimensionKey(studentId, req);
        String redisKey = redisKey(studentId, dimensionKey);
        SseEmitter emitter = new SseEmitter(600_000L);
        emitter.onTimeout(emitter::complete);

        aiExecutor.submit(() -> {
            Object lock = generationLocks.computeIfAbsent(dimensionKey, ignored -> new Object());
            synchronized (lock) {
                try {
                    if (!req.refreshRequested()) {
                        CachedTree cached = getCached(studentId, req, redisKey);
                        if (cached != null) {
                            log.info("知识树缓存命中：dimensions={}, source={}", dimensionKey, cached.source());
                            send(emitter, Map.of("type", "done",
                                    "content", objectMapper.writeValueAsString(cached.tree()),
                                    "cached", true, "provider", providerName, "source", cached.source()));
                            emitter.complete();
                            return;
                        }
                    }

                    send(emitter, Map.of("type", "stage", "content", "正在联网核对最新教材目录…"));
                    JsonNode skeleton = callForJson(providerName, skeletonPrompt(req));
                    ArrayNode chapters = (ArrayNode) skeleton.get("chapters");
                    if (chapters == null || chapters.isEmpty()) {
                        throw new IllegalStateException("AI 未能生成有效的章节目录，请重试");
                    }

                    int total = chapters.size();
                    send(emitter, Map.of("type", "progress", "content", "目录就绪，共 " + total + " 章，开始并行提炼知识点…",
                            "done", 0, "total", total));

                    AtomicInteger finished = new AtomicInteger();
                    List<CompletableFuture<Void>> futures = new ArrayList<>();
                    for (JsonNode chapter : chapters) {
                        futures.add(CompletableFuture.runAsync(() -> {
                            JsonNode filled = callForJson(providerName, chapterPrompt(req, chapter));
                            mergePoints((ObjectNode) chapter, filled);
                            int n = finished.incrementAndGet();
                            send(emitter, Map.of("type", "progress",
                                    "content", "已完成 " + n + "/" + total + " 章：" + chapter.path("title").asString(""),
                                    "done", n, "total", total));
                        }, aiExecutor));
                    }
                    CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();

                    ObjectNode result = objectMapper.createObjectNode();
                    result.put("region", req.region());
                    result.put("city", req.city());
                    result.put("grade", req.grade());
                    result.put("semester", req.semester());
                    result.put("subject", req.subject());
                    result.put("edition", req.edition());
                    result.put("year", req.year());
                    result.put("overview", skeleton.path("overview").asString(""));
                    result.set("chapters", chapters);

                    String content = objectMapper.writeValueAsString(result);
                    saveGenerated(studentId, req, providerName, providerManager.modelOf(providerName), content, redisKey);
                    send(emitter, Map.of("type", "done", "content", content,
                            "cached", false, "provider", providerName, "source", "generated"));
                    emitter.complete();
                } catch (Exception e) {
                    log.error("知识树生成失败：dimensions={}", dimensionKey, e);
                    try {
                        send(emitter, Map.of("type", "error", "content", friendlyError(e)));
                        emitter.complete();
                    } catch (Exception ignored) {
                        emitter.completeWithError(e);
                    }
                }
            }
        });
        return emitter;
    }

    /** 查询当前学生已有的知识树：优先 Redis，未命中回源 MySQL 并回填，不调用 AI 生成 */
    public Map<String, Object> lookup(KnowledgeRequest request, long studentId) {
        KnowledgeRequest req = normalizeRequest(request);
        String redisKey = redisKey(studentId, dimensionKey(studentId, req));
        CachedTree cached = getCached(studentId, req, redisKey);
        if (cached == null) {
            return Map.of("found", false);
        }
        return Map.of("found", true, "source", cached.source(), "tree", cached.tree());
    }

    /** 先查 Redis，未命中再查 MySQL；MySQL 命中后回填 Redis */
    private CachedTree getCached(long studentId, KnowledgeRequest req, String redisKey) {
        try {
            String cachedJson = redisTemplate.opsForValue().get(redisKey);
            if (cachedJson != null) {
                try {
                    return new CachedTree(objectMapper.readTree(cachedJson), "redis");
                } catch (Exception invalidJson) {
                    log.warn("Redis 知识树内容无效，已删除并回源 MySQL：key={}", redisKey);
                    redisTemplate.delete(redisKey);
                }
            }
        } catch (Exception redisError) {
            log.warn("Redis 暂不可用，回源 MySQL 查询知识树：{}", redisError.getMessage());
        }

        try {
            String storedJson = knowledgeTreeRepository.findByDimensions(studentId, req);
            if (storedJson != null) {
                JsonNode tree = objectMapper.readTree(storedJson);
                writeRedis(redisKey, tree);
                return new CachedTree(tree, "mysql");
            }
        } catch (Exception mysqlError) {
            log.warn("MySQL 知识树查询失败，将重新生成：{}", mysqlError.getMessage());
        }
        return null;
    }

    /** 生成成功后写入 MySQL 和 Redis，并重建结构化节点表；任一存储失败不影响本次结果返回 */
    private void saveGenerated(long studentId, KnowledgeRequest req, String provider, String model,
                               String content, String redisKey) {
        try {
            knowledgeTreeRepository.upsert(studentId, req, provider, model, content);
            log.info("知识树已写入 MySQL：dimensions={}", dimensionKey(studentId, req));
            // 同步重建 knowledge_node：批改关联知识点依赖稳定的节点 ID 与位置
            Long treeId = knowledgeTreeRepository.findIdByDimensions(
                    studentId, req.grade(), req.semester(), req.subject());
            if (treeId != null) {
                knowledgeNodeService.rebuild(treeId, studentId, content);
            }
        } catch (Exception mysqlError) {
            log.error("知识树写入 MySQL 失败，将仅尝试写入 Redis：{}", mysqlError.getMessage(), mysqlError);
        }
        writeRedis(redisKey, objectMapper.readTree(content));
    }

    private void writeRedis(String redisKey, JsonNode tree) {
        try {
            redisTemplate.opsForValue().set(redisKey, objectMapper.writeValueAsString(tree), redisTtl);
            log.info("知识树已写入 Redis：key={}, ttl={}", redisKey, redisTtl);
        } catch (Exception redisError) {
            log.warn("知识树写入 Redis 失败：{}", redisError.getMessage());
        }
    }

    /** 清空指定学生在 Redis 与 MySQL 中的全部知识树，返回数据库清除条数 */
    public int clearCache(long studentId) {
        try {
            Set<String> keys = redisTemplate.keys(redisKeyPrefix + studentId + ":*");
            if (keys != null && !keys.isEmpty()) {
                redisTemplate.delete(keys);
            }
            log.info("Redis 知识树缓存已清空：studentId={}, 共 {} 条", studentId, keys == null ? 0 : keys.size());
        } catch (Exception redisError) {
            log.warn("Redis 知识树缓存清空失败：{}", redisError.getMessage());
        }

        int cleared = knowledgeTreeRepository.deleteByStudent(studentId);
        knowledgeNodeService.clearNodes(studentId);
        log.info("MySQL 知识树缓存已清空：studentId={}, 共 {} 条", studentId, cleared);
        return cleared;
    }

    /** 调用 AI 并解析 JSON，失败自动重试一次 */
    private JsonNode callForJson(String providerName, String prompt) {
        RuntimeException last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                String reply = chatService.chat(providerName, List.of(
                        ChatMessage.system(JSON_SYSTEM_PROMPT),
                        ChatMessage.user(prompt)), true);
                return objectMapper.readTree(extractJson(reply));
            } catch (RuntimeException e) {
                last = e;
                log.warn("知识树 JSON 生成第 {} 次尝试失败：{}", attempt + 1, e.getMessage());
            }
        }
        throw last;
    }

    /** 去掉可能存在的 Markdown 代码块包裹，截取首个 { 到末个 } 之间的内容 */
    private String extractJson(String reply) {
        if (reply == null || reply.isBlank()) {
            throw new IllegalStateException("AI 返回了空内容");
        }
        int start = reply.indexOf('{');
        int end = reply.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalStateException("AI 返回内容不是 JSON");
        }
        return reply.substring(start, end + 1);
    }

    /** 把 AI 生成的各小节知识点合并回骨架章节，按标题优先、序号兜底对齐 */
    private void mergePoints(ObjectNode chapter, JsonNode filled) {
        ArrayNode sections = (ArrayNode) chapter.get("sections");
        JsonNode filledSections = filled.get("sections");
        if (sections == null || filledSections == null || !filledSections.isArray()) {
            throw new IllegalStateException("章节「" + chapter.path("title").asString("") + "」的知识点生成结果无效");
        }
        for (int i = 0; i < sections.size(); i++) {
            ObjectNode section = (ObjectNode) sections.get(i);
            JsonNode match = null;
            for (JsonNode fs : filledSections) {
                if (section.path("title").asString("").equals(fs.path("title").asString(""))) {
                    match = fs;
                    break;
                }
            }
            if (match == null && i < filledSections.size()) {
                match = filledSections.get(i);
            }
            JsonNode points = match == null ? null : match.get("points");
            section.set("points", points != null && points.isArray() ? points : objectMapper.createArrayNode());
        }
    }

    private String selectionText(KnowledgeRequest req) {
        return "地区：" + req.region() + "；城市：" + req.city() + "；年级：" + req.grade() + "；学期：" + req.semester()
                + "；学科：" + req.subject() + "；教材版本：" + req.edition()
                + "；教材年份：" + yearOf(req) + "（以该年份学校实际使用的最新修订版为准）。";
    }

    private String skeletonPrompt(KnowledgeRequest req) {
        return """
                请梳理指定教材整册的章节目录骨架。%s
                输出 JSON，结构如下：
                {"overview":"本册教材内容总览，80字以内","chapters":[{"title":"章/单元名称（含序号）","summary":"本章学习目标，40字以内","sections":[{"title":"小节名称（含序号）","summary":"小节内容说明，30字以内"}]}]}
                要求：
                1. 严格依据指定版本、指定年份正在使用的教材真实目录，覆盖整册全部章节，按教材顺序排列，不要遗漏或虚构单元；
                2. 必须使用联网搜索核对指定年份、地区、教材版本的真实目录，优先参考出版社官网、教育部门或学校公开来源，不要仅凭模型记忆；
                3. 若该教材在指定年份前后有修订（如新课标修订版），必须采用该年份现行的最新修订版目录，不要使用已停用的旧版目录；
                4. 每章包含 2~6 个小节，小节对应教材中的子目/课时；
                5. 该地区若使用地方教学安排，以地区实际教学要求为准；
                6. 只输出 JSON。
                """.formatted(selectionText(req));
    }

    private String chapterPrompt(KnowledgeRequest req, JsonNode chapter) {
        return """
                请为以下教材章节生成详细知识点。%s
                章节结构（必须保持小节数量、顺序与标题完全一致）：
                %s
                输出 JSON，结构如下：
                {"sections":[{"title":"与上面完全一致的小节标题","points":[{"name":"知识点名称，15字以内","detail":"详细讲解：定义/法则/公式/推导或背景，100~160字","keyPoints":["必须掌握的要点，2~3条，每条30字以内"],"example":"典型例题或例句，附简要解析，60~100字","mistake":"常见易错点及提醒，40~70字","importance":3}]}]}
                要求：
                1. 每个小节 3~5 个知识点，覆盖该小节全部核心内容，讲解深度符合该年级学生水平，内容与指定年份现行修订版教材一致，并使用联网搜索核对最新内容；
                2. importance 取值：3=重点必考，2=需要掌握，1=一般了解；
                3. 内容具体准确，公式用普通文本符号表达（如 a×b=b×a），不要使用 LaTeX；
                4. 只输出 JSON。
                """.formatted(selectionText(req), objectMapper.writeValueAsString(chapter));
    }

    private String friendlyError(Exception e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String msg = root.getMessage();
        if (msg != null && msg.contains("API Key")) {
            return msg;
        }
        // SSE 异步线程不经过 ApiExceptionHandler，这里同步识别欠费错误给出友好提示
        if (msg != null && (msg.contains("Arrearage") || msg.contains("overdue-payment"))) {
            return "AI 服务账户已欠费，请充值后重试，或切换到其他可用的 AI 服务";
        }
        return "知识树生成失败：" + (msg == null ? e.getClass().getSimpleName() : msg) + "，请重试";
    }

    /** SSE 推送（emitter 非线程安全，章节并行完成时需串行发送） */
    private void send(SseEmitter emitter, Map<String, Object> payload) {
        try {
            synchronized (emitter) {
                emitter.send(SseEmitter.event().data(objectMapper.writeValueAsString(payload)));
            }
        } catch (Exception e) {
            // 客户端断开：不再推送，但继续完成生成以便写入缓存
            log.debug("知识树进度推送失败（客户端可能已断开）：{}", e.getMessage());
        }
    }
}