package org.qwen.studyai.repository;

import lombok.RequiredArgsConstructor;
import org.qwen.studyai.dto.KnowledgeRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 知识树 MySQL 持久化：以学生 + 年级 + 学期 + 学科作为唯一键，
 * 每个学生一个学期的一门学科只保留一棵知识树（重新生成时覆盖）。
 */
@Repository
@RequiredArgsConstructor
public class KnowledgeTreeRepository {

    private final JdbcTemplate jdbcTemplate;

    public String findByDimensions(long studentId, KnowledgeRequest request) {
        List<String> rows = jdbcTemplate.query("""
                SELECT content
                FROM knowledge_tree
                WHERE student_id = ? AND grade = ? AND semester = ? AND subject = ?
                """,
                (rs, rowNum) -> rs.getString("content"),
                studentId, request.grade(), request.semester(), request.subject());
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 写入知识树；命中四维唯一键时整行覆盖（教材版本/年份等选择变化不会另存新树） */
    public void upsert(long studentId, KnowledgeRequest request, String provider, String model, String content) {
        jdbcTemplate.update("""
                INSERT INTO knowledge_tree
                    (student_id, region, city, grade, semester, subject, edition, year, provider, model, content)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                    region = VALUES(region),
                    city = VALUES(city),
                    edition = VALUES(edition),
                    year = VALUES(year),
                    provider = VALUES(provider),
                    model = VALUES(model),
                    content = VALUES(content),
                    updated_at = CURRENT_TIMESTAMP(3)
                """,
                studentId,
                request.region(), request.city(), request.grade(), request.semester(),
                request.subject(), request.edition(), request.year(),
                provider, model, content);
    }

    /** 按四维查知识树主键（节点表以 tree_id 关联） */
    public Long findIdByDimensions(long studentId, String grade, String semester, String subject) {
        List<Long> ids = jdbcTemplate.query("""
                SELECT id
                FROM knowledge_tree
                WHERE student_id = ? AND grade = ? AND semester = ? AND subject = ?
                """,
                (rs, rowNum) -> rs.getLong("id"),
                studentId, grade, semester, subject);
        return ids.isEmpty() ? null : ids.get(0);
    }

    /** 尚未生成节点的历史知识树（启动时自动迁移旧 JSON） */
    public List<StoredTree> listTreesWithoutNodes() {
        return jdbcTemplate.query("""
                SELECT t.id, t.student_id, t.content
                FROM knowledge_tree t
                WHERE NOT EXISTS (SELECT 1 FROM knowledge_node n WHERE n.tree_id = t.id)
                """,
                (rs, rowNum) -> new StoredTree(rs.getLong("id"), rs.getLong("student_id"), rs.getString("content")));
    }

    /** 知识树存储行：主键 + 学生 + JSON 内容 */
    public record StoredTree(long id, long studentId, String content) {
    }

    /** 清空指定学生的全部知识树，返回删除条数 */
    public int deleteByStudent(long studentId) {
        return jdbcTemplate.update("DELETE FROM knowledge_tree WHERE student_id = ?", studentId);
    }
}
