package org.qwen.studyai.controller;

import lombok.RequiredArgsConstructor;
import org.qwen.studyai.auth.CurrentUser;
import org.qwen.studyai.config.AuthInterceptor;
import org.qwen.studyai.dto.KnowledgeRequest;
import org.qwen.studyai.service.KnowledgeTreeService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

@RestController
@RequestMapping("/api/knowledge")
@RequiredArgsConstructor
public class KnowledgeController {

    private final KnowledgeTreeService knowledgeTreeService;

    /** 生成当前学生的知识树（SSE），事件数据为 JSON：{type: stage|progress|done|error, ...} */
    @PostMapping(value = "/tree", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter tree(@RequestAttribute(AuthInterceptor.AUTH_USER) CurrentUser user,
                           @RequestBody KnowledgeRequest request) {
        return knowledgeTreeService.generate(request, user.id());
    }

    /** 查询当前学生已有的知识树（Redis 优先、MySQL 兜底，不触发 AI），返回 {found, source, tree} */
    @PostMapping("/lookup")
    public Map<String, Object> lookup(@RequestAttribute(AuthInterceptor.AUTH_USER) CurrentUser user,
                                      @RequestBody KnowledgeRequest request) {
        return knowledgeTreeService.lookup(request, user.id());
    }

    /** 清空当前学生的知识树缓存，返回清除条数 */
    @DeleteMapping("/cache")
    public Map<String, Object> clearCache(@RequestAttribute(AuthInterceptor.AUTH_USER) CurrentUser user) {
        return Map.of("cleared", knowledgeTreeService.clearCache(user.id()));
    }
}