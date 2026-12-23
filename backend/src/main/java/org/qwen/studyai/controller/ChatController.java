package org.qwen.studyai.controller;

import lombok.RequiredArgsConstructor;
import org.qwen.studyai.service.AiChatService;
import org.qwen.studyai.service.AiProviderManager;
import org.qwen.studyai.dto.ChatRequest;
import org.qwen.studyai.dto.ChatResponse;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

    private final AiChatService chatService;
    private final AiProviderManager providerManager;

    /** 同步对话 */
    @PostMapping
    public ChatResponse chat(@RequestBody ChatRequest request) {
        String reply = chatService.chat(request.provider(), request.messages());
        return new ChatResponse(providerManager.resolveName(request.provider()), reply);
    }

    /** 流式对话（SSE），事件数据为 JSON：{type: delta|done|error, content} */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStream(@RequestBody ChatRequest request) {
        return chatService.chatStream(request.provider(), request.messages());
    }
}