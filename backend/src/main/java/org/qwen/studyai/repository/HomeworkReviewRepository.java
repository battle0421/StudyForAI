package org.qwen.studyai.repository;

import lombok.RequiredArgsConstructor;
import org.qwen.studyai.dto.ReviewSummaryView;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 作业批改结果持久化：主表 homework_review + 明细 homework_review_item + 节点关联 review_item_node。
 */
@Repository
@RequiredArgsConstructor
public class HomeworkReviewRepository {

    private final JdbcTemplate jdbcTemplate;

    /** 批改明细存储行（含主键，关联表按 item_id 挂接） */
    public record StoredItem(long id, int seq, String result, String question, String studentAnswer,
                             String chapterName, String sectionName, String knowledgeNames, String explanation) {
    }

    /** 批改记录头（历史详情校验归属与上下文） */
    public record ReviewHeader(long id, long studentId, String provider, String subject,
                               String grade, String semester, boolean linked, String summary,
                               int imageCount, int rightCount, int wrongCount, int unclearCount, String createdAt) {
    }

    public long insertReview(long studentId, String provider, String subject, String grade, String semester,
                             String note, boolean linked, String summary, int imageCount,
                             int rightCount, int wrongCount, int unclearCount) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO homework_review
                        (student_id, provider, subject, grade, semester, note, linked, summary,
                         image_count, right_count, wrong_count, unclear_count)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, studentId);
            ps.setString(2, provider);
            ps.setString(3, subject == null ? "" : subject);
            ps.setString(4, grade == null ? "" : grade);
            ps.setString(5, semester == null ? "" : semester);
            ps.setString(6, note);
            ps.setBoolean(7, linked);
            ps.setString(8, summary);
            ps.setInt(9, imageCount);
            ps.setInt(10, rightCount);
            ps.setInt(11, wrongCount);
            ps.setInt(12, unclearCount);
            return ps;
        }, keyHolder);
        return keyHolder.getKey() == null ? 0 : keyHolder.getKey().longValue();
    }

    public long insertItem(long reviewId, int seq, String result, String question, String studentAnswer,
                           String chapter, String section, String knowledgeNames, String explanation) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO homework_review_item
                        (review_id, seq, result, question, student_answer,
                         chapter_name, section_name, knowledge_names, explanation)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, reviewId);
            ps.setInt(2, seq);
            ps.setString(3, result);
            ps.setString(4, question);
            ps.setString(5, studentAnswer);
            ps.setString(6, chapter);
            ps.setString(7, section);
            ps.setString(8, knowledgeNames);
            ps.setString(9, explanation);
            return ps;
        }, keyHolder);
        return keyHolder.getKey() == null ? 0 : keyHolder.getKey().longValue();
    }

    public void insertItemNodes(long reviewId, long itemId, List<Long> nodeIds) {
        if (nodeIds == null || nodeIds.isEmpty()) {
            return;
        }
        List<Long> distinct = nodeIds.stream().distinct().toList();
        jdbcTemplate.batchUpdate("""
                INSERT INTO review_item_node (review_id, item_id, node_id) VALUES (?, ?, ?)
                """, distinct.stream().map(nodeId -> new Object[]{reviewId, itemId, nodeId}).toList());
    }

    /** 最近批改历史（按时间倒序） */
    public List<ReviewSummaryView> listByStudent(long studentId, int limit) {
        return jdbcTemplate.query("""
                SELECT id, subject, grade, semester, provider, image_count,
                       right_count, wrong_count, unclear_count, linked, summary,
                       DATE_FORMAT(created_at, '%Y-%m-%d %H:%i') AS created_at
                FROM homework_review
                WHERE student_id = ?
                ORDER BY created_at DESC, id DESC
                LIMIT ?
                """,
                (rs, rowNum) -> new ReviewSummaryView(
                        rs.getLong("id"), rs.getString("subject"), rs.getString("grade"),
                        rs.getString("semester"), rs.getString("provider"), rs.getInt("image_count"),
                        rs.getInt("right_count"), rs.getInt("wrong_count"), rs.getInt("unclear_count"),
                        rs.getBoolean("linked"), rs.getString("summary"), rs.getString("created_at")),
                studentId, limit);
    }

    /** 按主键取记录头（studentId 传 null 表示不校验归属） */
    public ReviewHeader findHeader(long reviewId, Long studentId) {
        List<ReviewHeader> rows = jdbcTemplate.query("""
                SELECT id, student_id, provider, subject, grade, semester, linked, summary,
                       image_count, right_count, wrong_count, unclear_count,
                       DATE_FORMAT(created_at, '%Y-%m-%d %H:%i') AS created_at
                FROM homework_review
                WHERE id = ?
                """,
                (rs, rowNum) -> new ReviewHeader(
                        rs.getLong("id"), rs.getLong("student_id"), rs.getString("provider"),
                        rs.getString("subject"), rs.getString("grade"), rs.getString("semester"),
                        rs.getBoolean("linked"), rs.getString("summary"), rs.getInt("image_count"),
                        rs.getInt("right_count"), rs.getInt("wrong_count"), rs.getInt("unclear_count"),
                        rs.getString("created_at")),
                reviewId);
        if (rows.isEmpty()) {
            return null;
        }
        ReviewHeader header = rows.get(0);
        return studentId != null && header.studentId() != studentId ? null : header;
    }

    public List<StoredItem> listItems(long reviewId) {
        return jdbcTemplate.query("""
                SELECT id, seq, result, question, student_answer,
                       chapter_name, section_name, knowledge_names, explanation
                FROM homework_review_item
                WHERE review_id = ?
                ORDER BY seq ASC, id ASC
                """,
                (rs, rowNum) -> new StoredItem(rs.getLong("id"), rs.getInt("seq"), rs.getString("result"),
                        rs.getString("question"), rs.getString("student_answer"),
                        rs.getString("chapter_name"), rs.getString("section_name"),
                        rs.getString("knowledge_names"), rs.getString("explanation")),
                reviewId);
    }

    /** 一次读出该批改的全部节点关联：item_id → node_id 列表 */
    public Map<Long, List<Long>> itemNodeMap(long reviewId) {
        Map<Long, List<Long>> map = new HashMap<>();
        jdbcTemplate.query("""
                SELECT item_id, node_id
                FROM review_item_node
                WHERE review_id = ?
                ORDER BY id ASC
                """,
                (rs, rowNum) -> {
                    map.computeIfAbsent(rs.getLong("item_id"), ignored -> new java.util.ArrayList<>())
                            .add(rs.getLong("node_id"));
                    return null;
                },
                reviewId);
        return map;
    }

    /** 知识树重新生成后清理失效节点的批改关联，并同步刷新受影响批改的 linked 标记 */
    public void removeNodeRefs(List<Long> nodeIds) {
        if (nodeIds == null || nodeIds.isEmpty()) {
            return;
        }
        List<Long> distinct = nodeIds.stream().distinct().toList();
        Object[] args = distinct.toArray();
        String placeholders = String.join(",", distinct.stream().map(ignored -> "?").toList());
        List<Long> reviewIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT review_id FROM review_item_node WHERE node_id IN (" + placeholders + ")",
                Long.class, args);
        if (reviewIds.isEmpty()) {
            return;
        }
        jdbcTemplate.update("DELETE FROM review_item_node WHERE node_id IN (" + placeholders + ")", args);
        // 关联全部失效的批改退回未关联知识树状态（题目明细仍保留章节/知识点名称快照）
        String reviewPlaceholders = String.join(",", reviewIds.stream().map(ignored -> "?").toList());
        jdbcTemplate.update("UPDATE homework_review SET linked = 0"
                + " WHERE id IN (" + reviewPlaceholders + ")"
                + " AND NOT EXISTS (SELECT 1 FROM review_item_node"
                + " WHERE review_item_node.review_id = homework_review.id)", reviewIds.toArray());
    }

    /** 删除指定学生的全部批改记录（含明细与关联） */
    public void deleteByStudent(long studentId) {
        jdbcTemplate.update("""
                DELETE FROM review_item_node
                WHERE review_id IN (SELECT id FROM homework_review WHERE student_id = ?)
                """, studentId);
        jdbcTemplate.update("""
                DELETE FROM homework_review_item
                WHERE review_id IN (SELECT id FROM homework_review WHERE student_id = ?)
                """, studentId);
        jdbcTemplate.update("DELETE FROM homework_review WHERE student_id = ?", studentId);
    }
}
