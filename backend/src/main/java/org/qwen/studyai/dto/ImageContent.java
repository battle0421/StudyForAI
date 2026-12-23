package org.qwen.studyai.dto;

/** 传递给视觉模型的图片内容，dataUrl 为内存中的 Base64 data URL。 */
public record ImageContent(String mimeType, String dataUrl) {
}
