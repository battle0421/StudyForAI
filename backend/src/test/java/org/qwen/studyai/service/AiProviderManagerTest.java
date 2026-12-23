package org.qwen.studyai.service;

import org.junit.jupiter.api.Test;
import org.qwen.studyai.config.AiProperties;
import org.qwen.studyai.exception.AiConfigException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AiProviderManagerTest {

    @Test
    void rejectsImageGenerationModelForVisionReview() {
        AiProperties.Provider provider = new AiProperties.Provider();
        provider.setApiKey("test-key");
        provider.setVisionModel("qwen-image-2.1-pro");
        AiProperties properties = new AiProperties();
        properties.setProviders(Map.of("bailian", provider));
        AiProviderManager manager = new AiProviderManager(properties);

        AiConfigException exception = assertThrows(AiConfigException.class,
                () -> manager.resolveVision("bailian"));

        assertEquals("vision-model 配置的是图片生成模型，请改用 qwen-vl 等图片理解模型", exception.getMessage());
    }

    @Test
    void acceptsVisionUnderstandingModel() {
        AiProperties.Provider provider = new AiProperties.Provider();
        provider.setApiKey("test-key");
        provider.setVisionModel("qwen-vl-max");
        AiProperties properties = new AiProperties();
        properties.setProviders(Map.of("bailian", provider));
        AiProviderManager manager = new AiProviderManager(properties);

        assertEquals(provider, manager.resolveVision("bailian"));
    }
}
