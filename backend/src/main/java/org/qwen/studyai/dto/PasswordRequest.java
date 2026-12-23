package org.qwen.studyai.dto;

/**
 * 修改密码请求。
 *
 * @param oldPassword 原密码（本人修改必填；管理员重置时忽略）
 * @param newPassword 新密码
 */
public record PasswordRequest(String oldPassword, String newPassword) {
}
