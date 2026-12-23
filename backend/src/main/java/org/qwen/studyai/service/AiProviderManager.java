package org.qwen.studyai.service;

import lombok.RequiredArgsConstructor;
import org.qwen.studyai.config.AiProperties;
import org.qwen.studyai.exception.AiConfigException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * AI 提供商管理器：按名称解析提供商配置，实现多提供商切换。
 */
@Component
@RequiredArgsConstructor
public class AiProviderManager {

    private final AiProperties properties;

    /** 解析提供商配置，name 为空时使用默认提供商 */
    public AiProperties.Provider resolve(String name) {
        String key = resolveName(name);
        AiProperties.Provider provider = properties.getProviders().get(key);
        if (provider == null) {
            throw new AiConfigException("未找到 AI 服务配置：" + key + "，可用服务：" + properties.getProviders().keySet());
        }
        if (!StringUtils.hasText(provider.getApiKey())) {
            throw new AiConfigException("AI 服务 [" + key + "] 尚未配置 API Key，请设置对应环境变量后重启后端");
        }
        return provider;
    }

    /** 解析实际生效的提供商名称 */
    public String resolveName(String name) {
        return StringUtils.hasText(name) ? name : properties.getDefaultProvider();
    }

    /** 解析支持图片理解的提供商配置 */
    public AiProperties.Provider resolveVision(String name) {
        AiProperties.Provider provider = resolve(name);
        if (!StringUtils.hasText(provider.getVisionModel())) {
            throw new AiConfigException("AI 服务 [" + resolveName(name) + "] 未配置图片理解模型，请设置 vision-model 后重试");
        }
        if (provider.getVisionModel().toLowerCase(Locale.ROOT).startsWith("qwen-image")) {
            throw new AiConfigException("vision-model 配置的是图片生成模型，请改用 qwen-vl 等图片理解模型");
        }
        return provider;
    }

    /** 获取提供商配置的模型名称，用于缓存隔离 */
    public String modelOf(String name) {
        String key = resolveName(name);
        AiProperties.Provider provider = properties.getProviders().get(key);
        return provider == null ? "unknown" : provider.getModel();
    }

    /** 列出所有提供商的公开信息（不暴露 API Key） */
    public List<Map<String, Object>> listProviders() {
        return properties.getProviders().entrySet().stream()
                .map(e -> Map.<String, Object>of(
                        "name", e.getKey(),
                        "model", e.getValue().getModel(),
                        "available", StringUtils.hasText(e.getValue().getApiKey()),
                        "visionAvailable", StringUtils.hasText(e.getValue().getApiKey())
                                && StringUtils.hasText(e.getValue().getVisionModel()),
                        "visionModel", StringUtils.hasText(e.getValue().getVisionModel())
                                ? e.getValue().getVisionModel() : ""))
                .toList();
    }
}