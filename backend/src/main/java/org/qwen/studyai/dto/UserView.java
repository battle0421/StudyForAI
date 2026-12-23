package org.qwen.studyai.dto;

/**
 * 对外暴露的用户信息（不含密码哈希等敏感字段）。
 *
 * @param id          用户主键
 * @param username    登录账号
 * @param role        角色：ADMIN / STUDENT
 * @param displayName 姓名
 * @param grade       年级
 * @param region      地区（省份）
 * @param city        城市
 * @param createdAt   创建时间（字符串，便于前端直接展示）
 */
public record UserView(
        long id,
        String username,
        String role,
        String displayName,
        String grade,
        String region,
        String city,
        String createdAt) {
}
