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

    /** 清空指定学生的全部知识树，返回删除条数 */
    public int deleteByStudent(long studentId) {
        return jdbcTemplate.update("DELETE FROM knowledge_tree WHERE student_id = ?", studentId);
    }
}
