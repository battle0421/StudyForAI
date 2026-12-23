package org.qwen.studyai.controller;

import lombok.RequiredArgsConstructor;
import org.qwen.studyai.service.AiProviderManager;
import org.qwen.studyai.config.AiProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/providers")
@RequiredArgsConstructor
public class ProviderController {

    private final AiProviderManager providerManager;
    private final AiProperties properties;

    /** 查询可用的 AI 提供商列表，供前端切换 */
    @GetMapping
    public Map<String, Object> list() {
        return Map.of(
                "defaultProvider", properties.getDefaultProvider(),
                "providers", providerManager.listProviders());
    }
}