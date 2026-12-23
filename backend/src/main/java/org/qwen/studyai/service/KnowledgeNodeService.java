package org.qwen.studyai.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.qwen.studyai.repository.HomeworkReviewRepository;
import org.qwen.studyai.repository.KnowledgeNodeRepository;
import org.qwen.studyai.repository.KnowledgeTreeRepository;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 知识树节点服务：把知识树 JSON 拆成 knowledge_node 行（章/节/知识点统一层级模型），
 * 为每个知识点提供全局稳定 ID 与树内位置（章/节/知识点下标），供作业批改关联知识点使用。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeNodeService {

    private final KnowledgeNodeRepository nodeRepository;
    private final KnowledgeTreeRepository treeRepository;
    private final HomeworkReviewRepository reviewRepository;
    private final ObjectMapper objectMapper;

    /** 知识点引用：稳定 ID + 与知识树 JSON 一致的位置下标 + 路径名称 */
    public record PointRef(long nodeId, int chapterIndex, int sectionIndex, int pointIndex,
                           String chapter, String section, String name) {

        public String path() {
            return chapter + " > " + section + " > " + name;
        }
    }

    /**
     * 按知识树 JSON 增量更新节点：节点顺序严格按 JSON 数组下标写入 sort，保证位置下标与前端渲染一致。
     * 同类型同标题路径的节点原地更新并复用原 ID（历史批改关联继续有效），
     * 新树中已不存在的节点删除并同步清理 review_item_node 关联。
     */
    public int rebuild(long treeId, long studentId, String contentJson) {
        JsonNode root;
        try {
            root = objectMapper.readTree(contentJson);
        } catch (Exception e) {
            log.warn("知识树 JSON 解析失败，跳过节点重建：treeId={}", treeId);
            return 0;
        }
        JsonNode chapters = root.get("chapters");
        if (chapters == null || !chapters.isArray()) {
            return 0;
        }
        // 把已有节点按标题路径建索引，重新生成时同名节点优先复用
        List<KnowledgeNodeRepository.NodeRow> oldRows = nodeRepository.listByTree(treeId);
        Map<Long, KnowledgeNodeRepository.NodeRow> oldById = new HashMap<>();
        for (KnowledgeNodeRepository.NodeRow row : oldRows) {
            oldById.put(row.id(), row);
        }
        Map<String, Deque<Long>> reuseQueue = new HashMap<>();
        for (KnowledgeNodeRepository.NodeRow row : oldRows) {
            String key = pathKey(row, oldById);
            if (key != null) {
                reuseQueue.computeIfAbsent(key, ignored -> new ArrayDeque<>()).add(row.id());
            }
        }
        Set<Long> keptIds = new HashSet<>();

        int count = 0;
        int chapterIndex = 0;
        for (JsonNode chapter : chapters) {
            String chapterTitle = chapter.path("title").asString("");
            long chapterId = upsert(reuseQueue, keptIds, treeId, studentId, null, "CHAPTER",
                    "C:" + chapterTitle, chapterTitle, chapterIndex, payloadOf(chapter));
            count++;
            int sectionIndex = 0;
            JsonNode sections = chapter.get("sections");
            if (sections != null && sections.isArray()) {
                for (JsonNode section : sections) {
                    String sectionTitle = section.path("title").asString("");
                    long sectionId = upsert(reuseQueue, keptIds, treeId, studentId, chapterId, "SECTION",
                            "S:" + chapterTitle + "/" + sectionTitle, sectionTitle, sectionIndex, payloadOf(section));
                    count++;
                    int pointIndex = 0;
                    JsonNode points = section.get("points");
                    if (points != null && points.isArray()) {
                        for (JsonNode point : points) {
                            String pointName = point.path("name").asString("");
                            upsert(reuseQueue, keptIds, treeId, studentId, sectionId, "POINT",
                                    "P:" + chapterTitle + "/" + sectionTitle + "/" + pointName,
                                    pointName, pointIndex, payloadOf(point));
                            count++;
                            pointIndex++;
                        }
                    }
                    sectionIndex++;
                }
            }
            chapterIndex++;
        }
        // 新树中已不存在的节点：先清理批改关联再删节点，保证相关表数据一致
        List<Long> removedIds = oldRows.stream()
                .map(KnowledgeNodeRepository.NodeRow::id)
                .filter(id -> !keptIds.contains(id))
                .toList();
        if (!removedIds.isEmpty()) {
            reviewRepository.removeNodeRefs(removedIds);
            nodeRepository.deleteByIds(removedIds);
        }
        log.info("知识树节点已重建：treeId={}, studentId={}, 节点数={}, 复用ID={}, 删除={}",
                treeId, studentId, count, keptIds.size(), removedIds.size());
        return count;
    }

    /** 优先复用同标题路径的原节点（原地更新，updated_at 自动刷新），无匹配则插入新节点 */
    private long upsert(Map<String, Deque<Long>> reuseQueue, Set<Long> keptIds, long treeId, long studentId,
                        Long parentId, String nodeType, String pathKey, String title, int sort, String payload) {
        Deque<Long> queue = reuseQueue.get(pathKey);
        Long oldId = queue == null ? null : queue.poll();
        if (oldId != null) {
            nodeRepository.updateNode(oldId, parentId, title, sort, payload);
            keptIds.add(oldId);
            return oldId;
        }
        return nodeRepository.insert(treeId, studentId, parentId, nodeType, title, sort, payload);
    }

    /** 还原已有节点的唯一标题路径，类型前缀与生成时的路径约定保持一致 */
    private String pathKey(KnowledgeNodeRepository.NodeRow row,
                           Map<Long, KnowledgeNodeRepository.NodeRow> byId) {
        KnowledgeNodeRepository.NodeRow parent =
                row.parentId() == null ? null : byId.get(row.parentId());
        return switch (row.nodeType()) {
            case "CHAPTER" -> "C:" + row.title();
            case "SECTION" -> parent == null ? null : "S:" + parent.title() + "/" + row.title();
            case "POINT" -> {
                if (parent == null) {
                    yield null;
                }
                KnowledgeNodeRepository.NodeRow chapter =
                        parent.parentId() == null ? null : byId.get(parent.parentId());
                yield chapter == null ? null
                        : "P:" + chapter.title() + "/" + parent.title() + "/" + row.title();
            }
            default -> null;
        };
    }

    /** 只保留除子结构外的信息，避免 payload 冗余整棵子树 */
    private String payloadOf(JsonNode node) {
        Map<String, JsonNode> fields = new HashMap<>();
        node.propertyStream().forEach(entry -> {
            String key = entry.getKey();
            if (!"sections".equals(key) && !"points".equals(key)) {
                fields.put(key, entry.getValue());
            }
        });
        try {
            return objectMapper.writeValueAsString(fields);
        } catch (Exception e) {
            return null;
        }
    }

    /** 启动时把历史 JSON 知识树自动迁移进节点表（幂等：已有节点的树跳过） */
    @EventListener(ApplicationReadyEvent.class)
    public void migrateLegacyTrees() {
        try {
            List<KnowledgeTreeRepository.StoredTree> pending = treeRepository.listTreesWithoutNodes();
            if (pending.isEmpty()) {
                return;
            }
            int total = 0;
            for (KnowledgeTreeRepository.StoredTree tree : pending) {
                total += rebuild(tree.id(), tree.studentId(), tree.content());
            }
            log.info("历史知识树节点迁移完成：共 {} 棵树、{} 个节点", pending.size(), total);
        } catch (Exception e) {
            log.warn("历史知识树节点迁移失败（不影响使用，重新生成知识树后会自动建节点）：{}", e.getMessage());
        }
    }

    /** 清空指定学生的全部节点（删学生/清知识树时联动） */
    public void clearNodes(long studentId) {
        try {
            nodeRepository.deleteByStudent(studentId);
        } catch (Exception e) {
            log.warn("清空知识树节点失败：studentId={}, {}", studentId, e.getMessage());
        }
    }

    /** 查询学生四维知识树的知识点清单（含稳定 ID 与位置）；无树或无节点返回空列表 */
    public List<PointRef> listPoints(long studentId, String grade, String semester, String subject) {
        if (grade == null || grade.isBlank() || semester == null || semester.isBlank()
                || subject == null || subject.isBlank()) {
            return List.of();
        }
        Long treeId;
        try {
            treeId = treeRepository.findIdByDimensions(studentId, grade.trim(), semester.trim(), subject.trim());
        } catch (Exception e) {
            log.warn("查询知识树主键失败：{}", e.getMessage());
            return List.of();
        }
        if (treeId == null) {
            return List.of();
        }
        return listPointsByTree(treeId);
    }

    /** 从节点表还原知识点清单，位置下标与知识树 JSON 渲染顺序一致 */
    public List<PointRef> listPointsByTree(long treeId) {
        List<KnowledgeNodeRepository.NodeRow> rows;
        try {
            rows = nodeRepository.listByTree(treeId);
        } catch (Exception e) {
            log.warn("查询知识树节点失败：treeId={}, {}", treeId, e.getMessage());
            return List.of();
        }
        // 节点按 sort,id 排序返回：先分类型分组，再按 章→节→点 三层遍历还原下标
        List<KnowledgeNodeRepository.NodeRow> chapters = new ArrayList<>();
        Map<Long, List<KnowledgeNodeRepository.NodeRow>> sectionsByChapter = new LinkedHashMap<>();
        Map<Long, List<KnowledgeNodeRepository.NodeRow>> pointsBySection = new LinkedHashMap<>();
        for (KnowledgeNodeRepository.NodeRow row : rows) {
            switch (row.nodeType()) {
                case "CHAPTER" -> chapters.add(row);
                case "SECTION" -> sectionsByChapter
                        .computeIfAbsent(row.parentId(), ignored -> new ArrayList<>()).add(row);
                case "POINT" -> pointsBySection
                        .computeIfAbsent(row.parentId(), ignored -> new ArrayList<>()).add(row);
                default -> {
                }
            }
        }
        List<PointRef> points = new ArrayList<>();
        for (int ci = 0; ci < chapters.size(); ci++) {
            KnowledgeNodeRepository.NodeRow chapter = chapters.get(ci);
            List<KnowledgeNodeRepository.NodeRow> sections =
                    sectionsByChapter.getOrDefault(chapter.id(), List.of());
            for (int si = 0; si < sections.size(); si++) {
                KnowledgeNodeRepository.NodeRow section = sections.get(si);
                List<KnowledgeNodeRepository.NodeRow> sectionPoints =
                        pointsBySection.getOrDefault(section.id(), List.of());
                for (int pi = 0; pi < sectionPoints.size(); pi++) {
                    points.add(new PointRef(sectionPoints.get(pi).id(), ci, si, pi,
                            chapter.title(), section.title(), sectionPoints.get(pi).title()));
                }
            }
        }
        return points;
    }
}
