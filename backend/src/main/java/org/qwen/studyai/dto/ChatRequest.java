package org.qwen.studyai.dto;

import java.util.List;

/**
 * 对话请求。
 *
 * @param provider AI 提供商名称，为空时使用默认提供商
 * @param messages 对话历史（前端维护，后端无状态）
 */
public record ChatRequest(String provider, List<ChatMessage> messages) {
}