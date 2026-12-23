package org.qwen.studyai.dto;

/** 登录成功响应：JWT + 用户信息 */
public record LoginResponse(String token, UserView user) {
}
