package org.qwen.studyai.repository;

import lombok.RequiredArgsConstructor;
import org.qwen.studyai.dto.UserView;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;

/**
 * 用户账号数据访问：管理员与学生共用一张 app_user 表，以 role 区分。
 */
@Repository
@RequiredArgsConstructor
public class UserRepository {

    private final JdbcTemplate jdbcTemplate;

    /** 含密码哈希的内部行记录，仅仓储层使用 */
    public record UserAccount(
            long id,
            String username,
            String passwordHash,
            String role,
            String displayName,
            String grade,
            String region,
            String city,
            boolean enabled,
            String createdAt) {

        public UserView toView() {
            return new UserView(id, username, role, displayName, grade, region, city, createdAt);
        }
    }

    private static final String COLUMNS =
            "id, username, password_hash, role, display_name, grade, region, city, enabled, "
                    + "DATE_FORMAT(created_at, '%Y-%m-%d %H:%i') AS created_at";

    private static final RowMapper<UserAccount> MAPPER = (rs, rowNum) -> new UserAccount(
            rs.getLong("id"),
            rs.getString("username"),
            rs.getString("password_hash"),
            rs.getString("role"),
            rs.getString("display_name"),
            rs.getString("grade"),
            rs.getString("region"),
            rs.getString("city"),
            rs.getBoolean("enabled"),
            rs.getString("created_at"));

    public UserAccount create(String username, String passwordHash, String role,
                              String displayName, String grade, String region, String city) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO app_user (username, password_hash, role, display_name, grade, region, city)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, username);
            ps.setString(2, passwordHash);
            ps.setString(3, role);
            ps.setString(4, displayName);
            ps.setString(5, grade);
            ps.setString(6, region);
            ps.setString(7, city);
            return ps;
        }, keyHolder);
        long id = keyHolder.getKey() == null ? 0 : keyHolder.getKey().longValue();
        return findById(id);
    }

    public UserAccount findById(long id) {
        List<UserAccount> rows = jdbcTemplate.query(
                "SELECT " + COLUMNS + " FROM app_user WHERE id = ?", MAPPER, id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public UserAccount findByUsername(String username) {
        List<UserAccount> rows = jdbcTemplate.query(
                "SELECT " + COLUMNS + " FROM app_user WHERE username = ?", MAPPER, username);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<UserView> listStudents() {
        return jdbcTemplate.query(
                "SELECT " + COLUMNS + " FROM app_user WHERE role = 'STUDENT' ORDER BY id",
                (rs, rowNum) -> MAPPER.mapRow(rs, rowNum).toView());
    }

    public void updateProfile(long id, String displayName, String grade, String region, String city) {
        jdbcTemplate.update("""
                UPDATE app_user SET display_name = ?, grade = ?, region = ?, city = ? WHERE id = ?
                """, displayName, grade, region, city, id);
    }

    public void updatePassword(long id, String passwordHash) {
        jdbcTemplate.update("UPDATE app_user SET password_hash = ? WHERE id = ?", passwordHash, id);
    }

    public void delete(long id) {
        jdbcTemplate.update("DELETE FROM app_user WHERE id = ?", id);
    }

    public int countByRole(String role) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM app_user WHERE role = ?", Integer.class, role);
        return count == null ? 0 : count;
    }
}
