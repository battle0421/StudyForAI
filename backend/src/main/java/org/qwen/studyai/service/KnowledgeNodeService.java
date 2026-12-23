package org.qwen.studyai.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.qwen.studyai.repository.KnowledgeNodeRepository;
import org.qwen.studyai.repository.KnowledgeTreeRepository;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
    private final ObjectMapper objectMapper;

    /** 知识点引用：稳定 ID + 与知识树 JSON 一致的位置下标 + 路径名称 */
    public record PointRef(long nodeId, int chapterIndex, int sectionIndex, int pointIndex,
                           String chapter, String section, String name) {

        public String path() {
            return chapter + " > " + section + " > " + name;
        }
    }

    /**
     * 按知识树 JSON 重建节点：先删后插，幂等。
     * 节点顺序严格按 JSON 数组下标写入 sort，保证之后解析出的位置下标与前端渲染一致。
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
        nodeRepository.deleteByTree(treeId);
        int count = 0;
        int chapterIndex = 0;
        for (JsonNode chapter : chapters) {
            String chapterTitle = chapter.path("title").asString("");
            long chapterId = nodeRepository.insert(treeId, studentId, null, "CHAPTER",
                    chapterTitle, chapterIndex, payloadOf(chapter));
            count++;
            int sectionIndex = 0;
            JsonNode sections = chapter.get("sections");
            if (sections != null && sections.isArray()) {
                for (JsonNode section : sections) {
                    String sectionTitle = section.path("title").asString("");
                    long sectionId = nodeRepository.insert(treeId, studentId, chapterId, "SECTION",
                            sectionTitle, sectionIndex, payloadOf(section));
                    count++;
                    int pointIndex = 0;
                    JsonNode points = section.get("points");
                    if (points != null && points.isArray()) {
                        for (JsonNode point : points) {
                            nodeRepository.insert(treeId, studentId, sectionId, "POINT",
                                    point.path("name").asString(""), pointIndex, payloadOf(point));
                            count++;
                            pointIndex++;
                        }
                    }
                    sectionIndex++;
                }
            }
            chapterIndex++;
        }
        log.info("知识树节点已重建：treeId={}, studentId={}, 节点数={}", treeId, studentId, count);
        return count;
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
