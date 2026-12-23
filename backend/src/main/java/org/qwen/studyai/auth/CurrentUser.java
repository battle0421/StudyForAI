package org.qwen.studyai.auth;

/**
 * 从 JWT 中解析出的当前登录用户，贯穿拦截器与控制器。
 *
 * @param id          用户主键（知识树按此隔离，即 student_id）
 * @param username    登录账号
 * @param role        角色：ADMIN / STUDENT
 * @param displayName 显示姓名
 */
public record CurrentUser(long id, String username, String role, String displayName) {

    public boolean isAdmin() {
        return "ADMIN".equals(role);
    }
}
