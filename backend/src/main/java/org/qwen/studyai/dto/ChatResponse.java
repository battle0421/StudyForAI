package org.qwen.studyai.dto;

/**
 * 同步对话响应。
 *
 * @param provider 实际使用的提供商名称
 * @param reply    AI 完整回复
 */
public record ChatResponse(String provider, String reply) {
}