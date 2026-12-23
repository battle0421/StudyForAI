package org.qwen.studyai.dto;

/**
 * 管理员创建/更新学生请求。
 *
 * @param username    登录账号（创建必填；更新时忽略）
 * @param displayName 姓名
 * @param password    初始密码/重置密码（创建必填；更新时留空表示不改密码）
 * @param grade       年级
 * @param region      地区（省份）
 * @param city        城市
 */
public record StudentRequest(
        String username,
        String displayName,
        String password,
        String grade,
        String region,
        String city) {
}
