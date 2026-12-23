package org.qwen.studyai.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.qwen.studyai.dto.ChatMessage;
import org.qwen.studyai.dto.HomeworkReviewResponse;
import org.qwen.studyai.dto.ImageContent;
import org.qwen.studyai.dto.PointRefView;
import org.qwen.studyai.dto.ReviewItemView;
import org.qwen.studyai.dto.WeakPointView;
import org.qwen.studyai.repository.HomeworkReviewRepository;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 作业图片批改服务：优先本地 OCR（mica-ppocr）先把图片识别为文字、再调文本大模型批改，
 * OCR 不可用或文本模型失败时自动降级回视觉模型直传图片。
 * 把学生知识树的知识点清单注入提示词，要求模型输出结构化 JSON 逐题结果，
 * 解析校验后落库（批改记录 + 题目明细 + 知识点节点关联）。
 * 学生该学科尚无知识树时退化为 AI 自由文本标注章节知识点，流程不阻断。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HomeworkReviewService {

    private static final int MAX_IMAGES = 3;
    private static final long MAX_FILE_SIZE = 5 * 1024 * 1024;
    private static final long MAX_REQUEST_SIZE = 10 * 1024 * 1024;
    /** 知识点过多时提示词降级为「单元 > 知识点」两级，控制注入体积 */
    private static final int TWO_LEVEL_THRESHOLD = 220;
    /** OCR 文本注入提示词的长度上限，超出截断防止提示词膨胀 */
    private static final int MAX_OCR_CHARS = 8000;

    private static final String JSON_SYSTEM_PROMPT = """
            你是一位经验丰富的小学作业批改老师，请仔细阅读学生上传的作业图片，逐题完成批改。
            工作流程（必须严格遵守）：
            第一步：仔细观察图片，逐字转录每道题的题目内容（包括选项、填空等）。
            第二步：识别学生在每道题上的实际作答（选项字母、填写的单词、算式结果等）。
            第三步：自己先判断正确答案，再与学生作答对比。
            你只输出严格合法的 JSON：不输出任何解释、前后缀文字或 Markdown 代码块，
            字符串内不要出现未转义的引号与换行。
            """;

    /** 本地 OCR 前置流程的系统提示词：模型不再看图，基于 OCR 文本批改 */
    private static final String OCR_SYSTEM_PROMPT = """
            你是一位经验丰富的小学作业批改老师。学生作业图片已由本地 OCR 预先识别为文字（识别内容附在用户消息中），请逐题完成批改。
            工作流程（必须严格遵守）：
            第一步：从 OCR 文本中梳理每道题的题目内容（含选项、填空等）与学生的实际作答（通常紧跟题目或在括号/横线上）。
            第二步：自己先判断正确答案，再与学生作答对比。
            你只输出严格合法的 JSON：不输出任何解释、前后缀文字或 Markdown 代码块，
            字符串内不要出现未转义的引号与换行。
            """;

    private final AiChatService chatService;
    private final AiProviderManager providerManager;
    private final KnowledgeNodeService knowledgeNodeService;
    private final HomeworkReviewRepository reviewRepository;
    private final OcrService ocrService;
    private final ObjectMapper objectMapper;

    /** 解析结果：整体建议 + 逐题结构化明细（points 已通过清单校验） */
    record ParsedReview(String summary, List<ReviewItemView> items) {
    }

    public HomeworkReviewResponse review(MultipartFile[] images, String provider, String subject,
                                         String grade, String semester, String note, long studentId) {
        List<ImageContent> imageContents = validateAndConvert(images);
        validateText("年级", grade, 20);
        validateText("学期", semester, 20);
        validateText("学科", subject, 30);
        validateText("批改要求", note, 500);

        String providerName = providerManager.resolveName(provider);
        List<KnowledgeNodeService.PointRef> points =
                knowledgeNodeService.listPoints(studentId, grade, semester, subject);
        boolean linked = !points.isEmpty();
        log.info("作业批改：studentId={}, subject={}, grade={}, semester={}, 知识点清单={} 个",
                studentId, subject, grade, semester, points.size());

        String prompt = buildPrompt(imageContents.size(), grade, semester, subject, note, points, null);
        // 本地 OCR 前置：识别成功则走文本大模型（省视觉调用），失败自动回退视觉模型直传图片
        String ocrText = ocrService.recognize(imageContents);
        String reply = null;
        if (StringUtils.hasText(ocrText)) {
            log.info("批改走 OCR 文本链路：将 {} 字符的本地 OCR 结果注入提示词后调用文本模型", ocrText.length());
            try {
                reply = chatService.chat(providerName, List.of(
                        ChatMessage.system(OCR_SYSTEM_PROMPT),
                        ChatMessage.user(buildPrompt(imageContents.size(), grade, semester, subject,
                                note, points, truncateOcr(ocrText)))));
            } catch (Exception e) {
                log.warn("OCR 文本批改失败，回退视觉模型：{}", e.getMessage());
            }
        } else {
            log.info("本地 OCR 无可用结果，本次批改直接走视觉模型传图");
        }
        if (!StringUtils.hasText(reply)) {
            reply = chatService.chatWithImages(providerName, JSON_SYSTEM_PROMPT, prompt, imageContents);
        }
        if (!StringUtils.hasText(reply)) {
            throw new IllegalStateException("AI 没有返回批改结果，请稍后重试");
        }
        ParsedReview parsed = parseReview(extractJson(reply), points);

        int right = 0;
        int wrong = 0;
        int unclear = 0;
        for (ReviewItemView item : parsed.items()) {
            switch (item.result()) {
                case "RIGHT" -> right++;
                case "WRONG" -> wrong++;
                default -> unclear++;
            }
        }
        List<WeakPointView> weakPoints = weakPoints(parsed.items());

        Long reviewId = null;
        try {
            reviewId = persist(studentId, providerName, subject, grade, semester, note,
                    linked, parsed, imageContents.size(), right, wrong, unclear);
        } catch (Exception e) {
            // 落库失败不影响本次批改结果展示
            log.error("批改结果落库失败：studentId={}", studentId, e);
        }
        return new HomeworkReviewResponse(reviewId, providerName, linked, parsed.summary(),
                parsed.items(), weakPoints, right, wrong, unclear);
    }

    /** 历史详情：按存储行 + 当前知识树节点还原可跳转的知识点引用（节点已失效时保留名称快照） */
    public HomeworkReviewResponse detail(HomeworkReviewRepository.ReviewHeader header,
                                         List<HomeworkReviewRepository.StoredItem> items,
                                         Map<Long, List<Long>> itemNodeMap) {
        Map<Long, KnowledgeNodeService.PointRef> index = new HashMap<>();
        for (KnowledgeNodeService.PointRef ref : knowledgeNodeService
                .listPoints(header.studentId(), header.grade(), header.semester(), header.subject())) {
            index.put(ref.nodeId(), ref);
        }
        List<ReviewItemView> views = new ArrayList<>();
        for (HomeworkReviewRepository.StoredItem item : items) {
            List<PointRefView> points = new ArrayList<>();
            for (Long nodeId : itemNodeMap.getOrDefault(item.id(), List.of())) {
                KnowledgeNodeService.PointRef ref = index.get(nodeId);
                if (ref != null) {
                    points.add(toView(ref));
                }
            }
            views.add(new ReviewItemView(item.seq(), item.result(), item.question(), item.studentAnswer(),
                    item.chapterName(), item.sectionName(), item.knowledgeNames(), points, item.explanation()));
        }
        return new HomeworkReviewResponse(header.id(), header.provider(), header.linked(), header.summary(),
                views, weakPoints(views), header.rightCount(), header.wrongCount(), header.unclearCount());
    }

    /** 从 AI 返回的 JSON 文本解析逐题结果，pointIds 只保留清单内的合法编号（纯函数，便于测试） */
    static ParsedReview parseReview(String json, List<KnowledgeNodeService.PointRef> points) {
        Map<Long, KnowledgeNodeService.PointRef> allowed = new HashMap<>();
        for (KnowledgeNodeService.PointRef ref : points) {
            allowed.put(ref.nodeId(), ref);
        }
        ObjectMapper mapper = new ObjectMapper();
        JsonNode root;
        try {
            root = mapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("AI 返回的批改结果不是有效 JSON，请重试批改", e);
        }
        JsonNode items = root.get("items");
        if (items == null || !items.isArray() || items.isEmpty()) {
            throw new IllegalStateException("AI 没有返回逐题批改结果，请重试批改");
        }
        List<ReviewItemView> parsed = new ArrayList<>();
        int seq = 0;
        for (JsonNode item : items) {
            seq = item.path("seq").asInt(seq + 1);
            List<PointRefView> refs = new ArrayList<>();
            JsonNode pointIds = item.path("pointIds");
            if (pointIds.isArray()) {
                for (JsonNode idNode : pointIds) {
                    KnowledgeNodeService.PointRef ref = allowed.get(idNode.asLong(-1));
                    if (ref != null) {
                        refs.add(toView(ref));
                    }
                }
            }
            String knowledge = item.path("knowledge").asString("");
            if (knowledge.isBlank() && !refs.isEmpty()) {
                knowledge = refs.stream().map(PointRefView::name).reduce((a, b) -> a + "、" + b).orElse("");
            }
            parsed.add(new ReviewItemView(
                    seq,
                    normalizeResult(item.path("result").asString("")),
                    item.path("question").asString(""),
                    item.path("studentAnswer").asString(""),
                    refs.isEmpty() ? item.path("chapter").asString("") : refs.get(0).path().split(" > ")[0],
                    refs.isEmpty() ? item.path("section").asString("") : refs.get(0).path().split(" > ")[1],
                    knowledge,
                    refs,
                    item.path("explanation").asString("")));
        }
        return new ParsedReview(root.path("summary").asString(""), parsed);
    }

    /** 错题涉及的知识点按次数排序，取前 3 个作为本次薄弱点 */
    static List<WeakPointView> weakPoints(List<ReviewItemView> items) {
        Map<Long, int[]> counts = new LinkedHashMap<>();
        Map<Long, PointRefView> refs = new HashMap<>();
        for (ReviewItemView item : items) {
            if (!"WRONG".equals(item.result())) {
                continue;
            }
            for (PointRefView point : item.points()) {
                counts.computeIfAbsent(point.nodeId(), ignored -> new int[1])[0]++;
                refs.put(point.nodeId(), point);
            }
        }
        return counts.entrySet().stream()
                .sorted((a, b) -> b.getValue()[0] - a.getValue()[0])
                .limit(3)
                .map(entry -> {
                    PointRefView point = refs.get(entry.getKey());
                    return new WeakPointView(point.nodeId(), point.name(), point.path(), entry.getValue()[0],
                            point.chapterIndex(), point.sectionIndex(), point.pointIndex());
                })
                .toList();
    }

    private static PointRefView toView(KnowledgeNodeService.PointRef ref) {
        return new PointRefView(ref.nodeId(), ref.chapterIndex(), ref.sectionIndex(), ref.pointIndex(),
                ref.name(), ref.path());
    }

    /** 兼容模型可能输出的中文/符号标注 */
    private static String normalizeResult(String raw) {
        String value = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (value.contains("RIGHT") || value.contains("✓") || value.contains("正确")) {
            return "RIGHT";
        }
        if (value.contains("WRONG") || value.contains("✗") || value.contains("×") || value.contains("错误")) {
            return "WRONG";
        }
        return "UNCLEAR";
    }

    private Long persist(long studentId, String provider, String subject, String grade, String semester,
                         String note, boolean linked, ParsedReview parsed, int imageCount,
                         int right, int wrong, int unclear) {
        Long reviewId = reviewRepository.insertReview(studentId, provider, subject, grade, semester,
                note, linked, parsed.summary(), imageCount, right, wrong, unclear);
        for (ReviewItemView item : parsed.items()) {
            List<Long> nodeIds = item.points().stream().map(PointRefView::nodeId).toList();
            long itemId = reviewRepository.insertItem(reviewId, item.seq(), item.result(), item.question(),
                    item.studentAnswer(), item.chapter(), item.section(), item.knowledge(), item.explanation());
            reviewRepository.insertItemNodes(reviewId, itemId, nodeIds);
        }
        return reviewId;
    }

    private String buildPrompt(int pages, String grade, String semester, String subject, String note,
                               List<KnowledgeNodeService.PointRef> points, String ocrText) {
        boolean fromOcr = StringUtils.hasText(ocrText);
        StringBuilder sb = new StringBuilder();
        if (fromOcr) {
            sb.append("学生作业共 ").append(pages)
                    .append(" 页，已由本地 OCR 识别为下方文字，请逐题批改。\n");
        } else {
            sb.append("请批改下面上传的作业图片，共 ").append(pages).append(" 页。\n");
        }
        sb.append("年级：").append(displayValue(grade, "未指定"))
                .append("；学期：").append(displayValue(semester, "未指定"))
                .append("；学科：").append(displayValue(subject, "未指定")).append("\n")
                .append("其他要求：").append(displayValue(note, "无")).append("\n");

        if (fromOcr) {
            sb.append("\n===== 本地 OCR 识别内容（手写体可能存在识别错误、排版丢失，题号按原文顺序推断）=====\n")
                    .append(ocrText)
                    .append("\n===== OCR 内容结束 =====\n");
        }

        boolean linked = !points.isEmpty();
        if (linked) {
            sb.append("\n该学生本学期本学科的知识点清单（编号 | 单元 > 小节 > 知识点），判定每道题考查的知识点时只能从下面编号中选择：\n");
            if (points.size() > TWO_LEVEL_THRESHOLD) {
                for (KnowledgeNodeService.PointRef ref : points) {
                    sb.append('[').append(ref.nodeId()).append("] ")
                            .append(ref.chapter()).append(" > ").append(ref.name()).append('\n');
                }
            } else {
                for (KnowledgeNodeService.PointRef ref : points) {
                    sb.append('[').append(ref.nodeId()).append("] ").append(ref.path()).append('\n');
                }
            }
        } else {
            sb.append("\n（该学生尚未生成本学科的知识树，请依据作业内容自行标注所属单元、小节与知识点名称。）\n");
        }

        sb.append("\n只输出如下结构的 JSON，不要输出任何其他文字：\n")
                .append("{\"summary\":\"整体学习建议，2~3句，指出薄弱知识点并鼓励\",\"items\":[{")
                .append("\"seq\":1,\"result\":\"RIGHT\",\"question\":\"题干（保留关键信息）\",")
                .append("\"studentAnswer\":\"学生作答\",");
        if (linked) {
            sb.append("\"pointIds\":[清单编号,可空],");
        } else {
            sb.append("\"chapter\":\"单元名\",\"section\":\"小节名\",\"knowledge\":\"知识点名\",");
        }
        sb.append("\"explanation\":\"1句话解析对错依据或核心思路\"}]}\n")
                .append("要求：\n")
                .append("1. 每道题一条 item，按题号顺序排列，不能遗漏；每道题都要有 explanation；\n")
                .append("2. result 只能是 RIGHT（正确）、WRONG（错误）、UNCLEAR（图片模糊无法辨认）三者之一；\n");
        if (linked) {
            sb.append("3. pointIds 只能取上面清单中的编号，每题选 0~3 个最相关的，没有合适的用空数组；\n");
        } else {
            sb.append("3. chapter/section/knowledge 依据题目内容简要标注，无法判断就留空字符串；\n");
        }
        sb.append("4. ").append(fromOcr
                        ? "OCR 文本中残缺、混乱或无法辨认的内容要明确标 UNCLEAR 并说明，不要编造题目或答案；\n"
                        : "图片模糊、被遮挡或无法辨认的内容要明确标 UNCLEAR 并说明，绝对不要编造题目或答案；\n")
                .append("5. 看不清学生写的什么就标 UNCLEAR，不要猜测；\n")
                .append("6. 字符串内容用普通文本，不要使用 Markdown 符号、表格或 LaTeX。");
        return sb.toString();
    }

    /** OCR 文本超长截断，保留头部主体内容 */
    private static String truncateOcr(String ocrText) {
        return ocrText.length() <= MAX_OCR_CHARS
                ? ocrText
                : ocrText.substring(0, MAX_OCR_CHARS) + "\n（OCR 内容过长，后续已截断）";
    }

    /** 去掉可能存在的 Markdown 代码块包裹，截取首个 { 到末个 } */
    private String extractJson(String reply) {
        int start = reply.indexOf('{');
        int end = reply.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalStateException("AI 返回内容不是 JSON，请重试批改");
        }
        return reply.substring(start, end + 1);
    }

    private List<ImageContent> validateAndConvert(MultipartFile[] images) {
        if (images == null || images.length == 0) {
            throw new IllegalArgumentException("请至少上传一张作业图片");
        }
        if (images.length > MAX_IMAGES) {
            throw new IllegalArgumentException("每次最多上传 " + MAX_IMAGES + " 张作业图片");
        }

        List<ImageContent> contents = new ArrayList<>();
        long totalSize = 0;
        for (MultipartFile image : images) {
            if (image == null || image.isEmpty()) {
                throw new IllegalArgumentException("存在空的图片文件，请重新选择");
            }
            if (image.getSize() > MAX_FILE_SIZE) {
                throw new IllegalArgumentException("单张图片不能超过 5MB");
            }
            totalSize += image.getSize();
            if (totalSize > MAX_REQUEST_SIZE) {
                throw new IllegalArgumentException("每次上传的图片总大小不能超过 10MB");
            }

            String mimeType = normalizeMimeType(image.getContentType());
            byte[] bytes;
            try {
                bytes = image.getBytes();
            } catch (IOException e) {
                throw new IllegalArgumentException("读取图片失败，请重新上传", e);
            }
            if (!hasValidSignature(bytes, mimeType)) {
                throw new IllegalArgumentException("图片格式无效，请上传真实的 JPEG、PNG 或 WebP 图片");
            }
            String dataUrl = "data:" + mimeType + ";base64," + Base64.getEncoder().encodeToString(bytes);
            contents.add(new ImageContent(mimeType, dataUrl));
        }
        return contents;
    }

    private String normalizeMimeType(String contentType) {
        if (contentType == null) {
            throw new IllegalArgumentException("无法识别图片格式，请上传 JPEG、PNG 或 WebP 图片");
        }
        String mimeType = contentType.toLowerCase(Locale.ROOT);
        if ("image/jpg".equals(mimeType)) {
            return "image/jpeg";
        }
        if (!List.of("image/jpeg", "image/png", "image/webp").contains(mimeType)) {
            throw new IllegalArgumentException("仅支持 JPEG、PNG 和 WebP 格式的图片");
        }
        return mimeType;
    }

    private boolean hasValidSignature(byte[] bytes, String mimeType) {
        return switch (mimeType) {
            case "image/jpeg" -> bytes.length >= 3
                    && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8 && (bytes[2] & 0xff) == 0xff;
            case "image/png" -> bytes.length >= 8
                    && (bytes[0] & 0xff) == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4e && bytes[3] == 0x47
                    && bytes[4] == 0x0d && bytes[5] == 0x0a && bytes[6] == 0x1a && bytes[7] == 0x0a;
            case "image/webp" -> bytes.length >= 12
                    && bytes[0] == 0x52 && bytes[1] == 0x49 && bytes[2] == 0x46 && bytes[3] == 0x46
                    && bytes[8] == 0x57 && bytes[9] == 0x45 && bytes[10] == 0x42 && bytes[11] == 0x50;
            default -> false;
        };
    }

    private void validateText(String field, String value, int maxLength) {
        if (value != null && value.trim().length() > maxLength) {
            throw new IllegalArgumentException(field + "不能超过 " + maxLength + " 个字符");
        }
    }

    private String displayValue(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }
}
