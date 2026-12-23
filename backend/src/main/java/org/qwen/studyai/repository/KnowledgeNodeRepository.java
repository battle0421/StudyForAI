package org.qwen.studyai.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Types;
import java.util.List;

/**
 * 知识树节点持久化：章/节/知识点统一层级模型（node_type 标记 CHAPTER/SECTION/POINT）。
 * 重建策略为按标题路径对比：同名节点原地更新复用原 ID，失效节点批量删除，保证批改关联稳定。
 */
@Repository
@RequiredArgsConstructor
public class KnowledgeNodeRepository {

    private final JdbcTemplate jdbcTemplate;

    /** 节点行：读取整棵树时按 sort 排序，位置与知识树 JSON 数组下标一致 */
    public record NodeRow(long id, Long parentId, String nodeType, String title, int sort) {
    }

    public boolean hasNodes(long treeId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM knowledge_node WHERE tree_id = ?", Integer.class, treeId);
        return count != null && count > 0;
    }

    public void deleteByTree(long treeId) {
        jdbcTemplate.update("DELETE FROM knowledge_node WHERE tree_id = ?", treeId);
    }

    public void deleteByStudent(long studentId) {
        jdbcTemplate.update("DELETE FROM knowledge_node WHERE student_id = ?", studentId);
    }

    public void deleteByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        String placeholders = String.join(",", ids.stream().map(ignored -> "?").toList());
        jdbcTemplate.update("DELETE FROM knowledge_node WHERE id IN (" + placeholders + ")",
                ids.toArray());
    }

    /** 原地更新已有节点（名称/位置/内容），主键不变，updated_at 由数据库自动刷新 */
    public void updateNode(long id, Long parentId, String title, int sort, String payloadJson) {
        jdbcTemplate.update("""
                UPDATE knowledge_node
                SET parent_id = ?, title = ?, sort = ?, payload = ?
                WHERE id = ?
                """, parentId, title, sort, payloadJson, id);
    }

    /** 插入单个节点并回查自增主键 */
    public long insert(long treeId, long studentId, Long parentId, String nodeType,
                       String title, int sort, String payloadJson) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO knowledge_node (tree_id, student_id, parent_id, node_type, title, sort, payload)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, treeId);
            ps.setLong(2, studentId);
            if (parentId == null) {
                ps.setNull(3, Types.BIGINT);
            } else {
                ps.setLong(3, parentId);
            }
            ps.setString(4, nodeType);
            ps.setString(5, title);
            ps.setInt(6, sort);
            ps.setString(7, payloadJson);
            return ps;
        }, keyHolder);
        return keyHolder.getKey() == null ? 0 : keyHolder.getKey().longValue();
    }

    /** 按树读取全部节点（章、节、知识点均含），顺序与生成时一致 */
    public List<NodeRow> listByTree(long treeId) {
        return jdbcTemplate.query("""
                SELECT id, parent_id, node_type, title, sort
                FROM knowledge_node
                WHERE tree_id = ?
                ORDER BY sort ASC, id ASC
                """,
                (rs, rowNum) -> new NodeRow(rs.getLong("id"),
                        rs.getObject("parent_id") == null ? null : rs.getLong("parent_id"),
                        rs.getString("node_type"), rs.getString("title"), rs.getInt("sort")),
                treeId);
    }
}
