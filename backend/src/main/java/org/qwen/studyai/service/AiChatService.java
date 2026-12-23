package org.qwen.studyai.service;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiChatRequestParameters;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.qwen.studyai.config.AiProperties;
import org.qwen.studyai.dto.ChatMessage;
import org.qwen.studyai.dto.ImageContent;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AI 对话服务：基于 LangChain4j 的 OpenAI 兼容客户端统一调用各提供商，
 * 支持同步、流式（SSE）与图片理解三种模式。
 * ChatModel 实例按提供商缓存复用；联网搜索的厂商私有字段（bailian enable_search /
 * deepseek web_search 工具）通过 customParameters 注入请求体。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiChatService {

    /** 知识树等长文本生成耗时较久，读超时放宽到 5 分钟 */
    private static final Duration REQUEST_TIMEOUT = Duration.ofMinutes(5);

    private final AiProviderManager providerManager;
    private final AiProperties properties;
    private final ObjectMapper objectMapper;

    /** 模型实例线程安全，按 provider|model 缓存，避免每次请求重建连接池 */
    private final Map<String, ChatModel> chatModels = new ConcurrentHashMap<>();
    private final Map<String, StreamingChatModel> streamingModels = new ConcurrentHashMap<>();

    /** 同步对话：一次性返回完整回复 */
    public String chat(String providerName, List<ChatMessage> messages) {
        return chat(providerName, messages, false);
    }

    /** 同步对话：webSearch 为 true 时使用提供商原生联网搜索 */
    public String chat(String providerName, List<ChatMessage> messages, boolean webSearch) {
        AiProperties.Provider provider = providerManager.resolve(providerName);
        ChatRequest.Builder request = ChatRequest.builder().messages(toLcMessages(messages));
        OpenAiChatRequestParameters searchParameters = webSearch ? webSearchParameters(provider) : null;
        if (searchParameters != null) {
            request.parameters(searchParameters);
        }
        log.info("AI 调用入参：provider={}, webSearch={}, messages={}",
                providerName, webSearch, safeJson(messages));
        long start = System.currentTimeMillis();
        ChatResponse response = chatModel(providerName, provider, provider.getBaseUrl(),
                        provider.getModel(), null).chat(request.build());
        String content = response.aiMessage().text();
        log.info("AI 调用出参：provider={}, elapsed={}ms, content={}",
                providerName, System.currentTimeMillis() - start, content);
        return content;
    }

    /** 图片理解对话：使用提供商配置的视觉模型，图片以 data URL 传递且不落盘 */
    public String chatWithImages(String providerName, String systemPrompt, String userPrompt,
                                 List<ImageContent> images) {
        AiProperties.Provider provider = providerManager.resolveVision(providerName);
        // 图片放在文本前面，让模型先"看图"再读指令，提高识别准确率
        List<Content> contents = new ArrayList<>();
        for (ImageContent image : images) {
            contents.add(dev.langchain4j.data.message.ImageContent
                    .from(image.dataUrl(), dev.langchain4j.data.message.ImageContent.DetailLevel.HIGH));
        }
        contents.add(TextContent.from(userPrompt));
        ChatRequest request = ChatRequest.builder()
                .messages(SystemMessage.from(systemPrompt), UserMessage.from(contents))
                // 低温度减少幻觉，让模型更忠实于图片内容
                .parameters(OpenAiChatRequestParameters.builder().temperature(0.1).build())
                .build();
        log.info("AI 图片理解调用：provider={}, model={}, imageCount={}",
                providerName, provider.getVisionModel(), images.size());
        long start = System.currentTimeMillis();
        ChatResponse response = chatModel(providerName, provider, visionBaseUrl(provider),
                        provider.getVisionModel(), 0.1)
                .chat(request);
        String content = response.aiMessage().text();
        log.info("AI 图片理解出参：provider={}, elapsed={}ms, content={}",
                providerName, System.currentTimeMillis() - start, content);
        return content;
    }

    /** 流式对话：通过 SSE 把 AI 的增量回复实时推送给前端 */
    public SseEmitter chatStream(String providerName, List<ChatMessage> messages) {
        AiProperties.Provider provider = providerManager.resolve(providerName);
        SseEmitter emitter = new SseEmitter(180_000L);
        emitter.onTimeout(emitter::complete);
        log.info("AI 流式调用入参：provider={}, messages={}", providerName, safeJson(messages));
        long start = System.currentTimeMillis();
        StringBuilder fullResponse = new StringBuilder();
        streamingModel(providerName, provider).chat(toLcMessages(messages), new StreamingChatResponseHandler() {
            @Override
            public void onPartialResponse(String partialResponse) {
                fullResponse.append(partialResponse);
                try {
                    sendEvent(emitter, "delta", partialResponse);
                } catch (Exception e) {
                    // 客户端断开：不再推送，剩余流由 onComplete 统一收尾
                    log.debug("SSE 增量推送失败（客户端可能已断开）：{}", e.getMessage());
                }
            }

            @Override
            public void onCompleteResponse(ChatResponse response) {
                log.info("AI 流式调用出参：provider={}, elapsed={}ms, content={}",
                        providerName, System.currentTimeMillis() - start, fullResponse);
                try {
                    sendEvent(emitter, "done", "");
                } catch (Exception ignored) {
                    // 客户端已断开，直接完成即可
                }
                emitter.complete();
            }

            @Override
            public void onError(Throwable error) {
                log.error("AI 流式调用异常：provider={}, elapsed={}ms, partialContent={}",
                        providerName, System.currentTimeMillis() - start, fullResponse, error);
                try {
                    sendEvent(emitter, "error", "AI 服务调用异常：" + error.getMessage());
                    emitter.complete();
                } catch (Exception ignored) {
                    emitter.completeWithError(error);
                }
            }
        });
        return emitter;
    }

    /** 按「提供商 + 接口地址 + 模型 + 温度」缓存同步模型实例 */
    private ChatModel chatModel(String providerName, AiProperties.Provider provider,
                                String baseUrl, String modelName, Double temperature) {
        String key = providerName + "|" + baseUrl + "|" + modelName + "|" + temperature;
        return chatModels.computeIfAbsent(key, ignored -> {
            OpenAiChatModel.OpenAiChatModelBuilder builder = OpenAiChatModel.builder()
                    .baseUrl(baseUrl)
                    .apiKey(provider.getApiKey())
                    .modelName(modelName)
                    .timeout(REQUEST_TIMEOUT);
            if (temperature != null) {
                builder.temperature(temperature);
            }
            return builder.build();
        });
    }

    /** 视觉模型专用接口地址（如百炼专属 MaaS 工作空间端点）；未配置时回退通用 base-url */
    private String visionBaseUrl(AiProperties.Provider provider) {
        return StringUtils.hasText(provider.getVisionBaseUrl())
                ? provider.getVisionBaseUrl()
                : provider.getBaseUrl();
    }

    private StreamingChatModel streamingModel(String providerName, AiProperties.Provider provider) {
        return streamingModels.computeIfAbsent(providerName, ignored -> OpenAiStreamingChatModel.builder()
                .baseUrl(provider.getBaseUrl())
                .apiKey(provider.getApiKey())
                .modelName(provider.getModel())
                .timeout(REQUEST_TIMEOUT)
                .build());
    }

    /** DTO 消息转 LangChain4j 消息；无 system 时自动补充全局教学角色提示词 */
    private List<dev.langchain4j.data.message.ChatMessage> toLcMessages(List<ChatMessage> messages) {
        List<dev.langchain4j.data.message.ChatMessage> result = new ArrayList<>();
        boolean hasSystem = messages.stream().anyMatch(m -> "system".equals(m.role()));
        if (!hasSystem) {
            result.add(SystemMessage.from(properties.getSystemPrompt()));
        }
        for (ChatMessage message : messages) {
            switch (message.role()) {
                case "system" -> result.add(SystemMessage.from(message.content()));
                case "assistant" -> result.add(AiMessage.from(message.content()));
                default -> result.add(UserMessage.from(message.content()));
            }
        }
        return result;
    }

    /** 按提供商协议构造联网搜索请求参数（厂商私有字段经 customParameters 透传） */
    private OpenAiChatRequestParameters webSearchParameters(AiProperties.Provider provider) {
        if (!provider.isWebSearchEnabled()) {
            log.warn("AI 服务 [{}] 未启用联网搜索，本次将仅使用模型知识生成", provider.getModel());
            return null;
        }
        Map<String, Object> custom = new LinkedHashMap<>();
        if ("bailian".equalsIgnoreCase(provider.getWebSearchProtocol())) {
            custom.put("enable_search", true);
            custom.put("enable_thinking", true);
            custom.put("include_tool_usage", true);
            custom.put("search_options", Map.of(
                    "search_strategy", "max",
                    "forced_search", true,
                    "enable_source", true));
        } else {
            custom.put("tools", List.of(Map.of("type", "deepseek_web_search")));
            custom.put("thinking", Map.of("type", "enabled"));
        }
        return OpenAiChatRequestParameters.builder().customParameters(custom).build();
    }

    /** 序列化日志内容，失败时降级为字符串，避免日志影响业务 */
    private String safeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    private void sendEvent(SseEmitter emitter, String type, String content) {
        try {
            emitter.send(SseEmitter.event().data(
                    objectMapper.writeValueAsString(Map.of("type", type, "content", content))));
        } catch (Exception e) {
            throw new IllegalStateException("SSE 推送失败", e);
        }
    }
}
