package org.qwen.studyai.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.qwen.studyai.config.AiProperties;
import org.qwen.studyai.dto.ChatMessage;
import org.qwen.studyai.dto.ImageContent;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.stream.Stream;

/**
 * AI 对话服务：通过 OpenAI 兼容接口调用各提供商，支持同步与 SSE 流式两种模式。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiChatService {

    private final AiProviderManager providerManager;
    private final AiProperties properties;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final ExecutorService aiExecutor;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    /** 同步对话：一次性返回完整回复 */
    public String chat(String providerName, List<ChatMessage> messages) {
        return chat(providerName, messages, false);
    }

    /** 同步对话：webSearch 为 true 时使用提供商原生联网搜索 */
    public String chat(String providerName, List<ChatMessage> messages, boolean webSearch) {
        AiProperties.Provider provider = providerManager.resolve(providerName);
        Map<String, Object> payload = buildPayload(provider, messages, false, webSearch);
        log.info("AI 调用入参：provider={}, webSearch={}, request={}", providerName, webSearch, safeJson(payload));
        return postCompletion(providerName, provider, payload);
    }

    /** 图片理解对话：使用提供商配置的视觉模型，图片以 data URL 传递且不落盘 */
    public String chatWithImages(String providerName, String systemPrompt, String userPrompt,
                                 List<ImageContent> images) {
        AiProperties.Provider provider = providerManager.resolveVision(providerName);
        // 图片放在文本前面，让模型先“看图”再读指令，提高识别准确率
        List<Map<String, Object>> userContent = new ArrayList<>();
        images.forEach(image -> userContent.add(Map.of(
                "type", "image_url",
                "image_url", Map.of("url", image.dataUrl(), "detail", "high"))));
        userContent.add(Map.of("type", "text", "text", userPrompt));

        Map<String, Object> payload = new HashMap<>();
        payload.put("model", provider.getVisionModel());
        payload.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userContent)));
        payload.put("stream", false);
        // 低温度减少幻觉，让模型更忠实于图片内容
        payload.put("temperature", 0.1);
        log.info("AI 图片理解调用：provider={}, model={}, imageCount={}",
                providerName, provider.getVisionModel(), images.size());
        return postCompletion(providerName, provider, payload);
    }

    /** 调用 OpenAI 兼容同步接口并提取回复内容 */
    private String postCompletion(String providerName, AiProperties.Provider provider, Map<String, Object> payload) {
        long start = System.currentTimeMillis();
        CompletionResponse response = restClient.post()
                .uri(provider.getBaseUrl() + "/chat/completions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + provider.getApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(CompletionResponse.class);
        log.info("AI 调用出参：provider={}, elapsed={}ms, response={}",
                providerName, System.currentTimeMillis() - start, safeJson(response));
        if (response == null || response.choices() == null || response.choices().isEmpty()) {
            throw new IllegalStateException("AI 服务返回了空响应");
        }
        return response.choices().get(0).message().content();
    }

    /** 流式对话：通过 SSE 把 AI 的增量回复实时推送给前端 */
    public SseEmitter chatStream(String providerName, List<ChatMessage> messages) {
        AiProperties.Provider provider = providerManager.resolve(providerName);
        SseEmitter emitter = new SseEmitter(180_000L);

        String requestJson = objectMapper.writeValueAsString(buildPayload(provider, messages, true, false));
        log.info("AI 流式调用入参：provider={}, request={}", providerName, requestJson);
        long start = System.currentTimeMillis();
        HttpRequest request = HttpRequest.newBuilder(URI.create(provider.getBaseUrl() + "/chat/completions"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + provider.getApiKey())
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(requestJson, StandardCharsets.UTF_8))
                .build();

        aiExecutor.submit(() -> {
            StringBuilder fullResponse = new StringBuilder();
            try {
                HttpResponse<Stream<String>> response = httpClient.send(request, HttpResponse.BodyHandlers.ofLines());
                if (response.statusCode() != 200) {
                    String errorBody = response.body().limit(5).reduce("", (a, b) -> a + b);
                    log.warn("AI 服务返回错误状态 {}: {}", response.statusCode(), errorBody);
                    sendEvent(emitter, "error", "AI 服务调用失败（HTTP " + response.statusCode() + "），请检查 API Key 和模型配置");
                    emitter.complete();
                    return;
                }
                response.body().forEach(line -> {
                    String delta = handleStreamLine(emitter, line);
                    if (delta != null) fullResponse.append(delta);
                });
                log.info("AI 流式调用出参：provider={}, elapsed={}ms, content={}",
                        providerName, System.currentTimeMillis() - start, fullResponse);
                sendEvent(emitter, "done", "");
                emitter.complete();
            } catch (Exception e) {
                log.error("AI 流式调用异常：provider={}, elapsed={}ms, partialContent={}",
                        providerName, System.currentTimeMillis() - start, fullResponse, e);
                try {
                    sendEvent(emitter, "error", "AI 服务调用异常：" + e.getMessage());
                    emitter.complete();
                } catch (Exception ignored) {
                    emitter.completeWithError(e);
                }
            }
        });
        return emitter;
    }

    /** 解析上游 SSE 数据行，提取增量内容并转发，返回本次增量 */
    private String handleStreamLine(SseEmitter emitter, String line) {
        if (!line.startsWith("data:")) {
            return null;
        }
        String data = line.substring(5).trim();
        if (data.isEmpty() || "[DONE]".equals(data)) {
            return null;
        }
        StreamChunk chunk = objectMapper.readValue(data, StreamChunk.class);
        if (chunk.choices() != null && !chunk.choices().isEmpty()) {
            String delta = chunk.choices().get(0).delta().content();
            if (delta != null && !delta.isEmpty()) {
                sendEvent(emitter, "delta", delta);
                return delta;
            }
        }
        return null;
    }

    private void sendEvent(SseEmitter emitter, String type, String content) {
        try {
            emitter.send(SseEmitter.event().data(
                    objectMapper.writeValueAsString(Map.of("type", type, "content", content))));
        } catch (Exception e) {
            // 客户端断开等场景，终止上游流的消费
            throw new IllegalStateException("SSE 推送失败", e);
        }
    }

    /** 序列化日志内容，失败时降级为字符串，避免日志影响业务 */
    private String safeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    /** 构造 OpenAI 兼容请求体，自动补充系统提示词 */
    private Map<String, Object> buildPayload(AiProperties.Provider provider, List<ChatMessage> messages,
                                             boolean stream, boolean webSearch) {
        List<Map<String, String>> fullMessages = new ArrayList<>();
        boolean hasSystem = messages.stream().anyMatch(m -> "system".equals(m.role()));
        if (!hasSystem) {
            fullMessages.add(Map.of("role", "system", "content", properties.getSystemPrompt()));
        }
        messages.forEach(m -> fullMessages.add(Map.of("role", m.role(), "content", m.content())));
        Map<String, Object> payload = new HashMap<>();
        payload.put("model", provider.getModel());
        payload.put("messages", fullMessages);
        payload.put("stream", stream);
        if (webSearch) {
            if (provider.isWebSearchEnabled()) {
                if ("bailian".equalsIgnoreCase(provider.getWebSearchProtocol())) {
                    payload.put("enable_search", true);
                    payload.put("enable_thinking", true);
                    payload.put("include_tool_usage", true);
                    payload.put("search_options", Map.of(
                            "search_strategy", "max",
                            "forced_search", true,
                            "enable_source", true));
                } else {
                    payload.put("tools", List.of(Map.of("type", "deepseek_web_search")));
                    payload.put("thinking", Map.of("type", "enabled"));
                }
            } else {
                log.warn("AI 服务 [{}] 未启用联网搜索，本次将仅使用模型知识生成", provider.getModel());
            }
        }
        return payload;
    }

    /** OpenAI 兼容同步响应结构（只声明用到的字段） */
    record CompletionResponse(List<Choice> choices, JsonNode usage,
                              @JsonProperty("search_info") JsonNode searchInfo) {
        record Choice(Message message, String finish_reason) {
        }

        record Message(String role, String content, JsonNode annotations,
                       @JsonProperty("server_tool_calls") JsonNode serverToolCalls) {
        }
    }

    /** OpenAI 兼容流式响应结构 */
    record StreamChunk(List<ChunkChoice> choices) {
        record ChunkChoice(Delta delta) {
        }

        record Delta(String content) {
        }
    }
}