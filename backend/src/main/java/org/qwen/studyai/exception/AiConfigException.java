package org.qwen.studyai.exception;

/** AI 服务配置异常（提供商不存在、缺少 API Key 等） */
public class AiConfigException extends RuntimeException {

    public AiConfigException(String message) {
        super(message);
    }
}