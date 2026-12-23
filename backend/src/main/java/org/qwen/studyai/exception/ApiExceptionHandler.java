package org.qwen.studyai.exception;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.Map;

@Slf4j
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(AiConfigException.class)
    public ResponseEntity<Map<String, String>> handleAiConfig(AiConfigException e) {
        return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, String>> handleUploadSize(MaxUploadSizeExceededException e) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(Map.of("error", "上传文件过大，单张图片不能超过 5MB，总大小不能超过 10MB"));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleInvalidArgument(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<Map<String, String>> handleAuthentication(AuthenticationException e) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(HttpClientErrorException.class)
    public ResponseEntity<Map<String, String>> handleHttpClientError(HttpClientErrorException e) {
        return mapAiHttpError(e.getStatusCode().value(), e.getResponseBodyAsString());
    }

    /** LangChain4j 调用提供商返回非 2xx 时抛出：statusCode 精确，响应体在 message 中 */
    @ExceptionHandler(dev.langchain4j.exception.HttpException.class)
    public ResponseEntity<Map<String, String>> handleLangChainHttpError(dev.langchain4j.exception.HttpException e) {
        return mapAiHttpError(e.statusCode(), e.getMessage());
    }

    /** LangChain4j 的非 HTTP 异常（超时、连接失败等） */
    @ExceptionHandler(dev.langchain4j.exception.LangChain4jException.class)
    public ResponseEntity<Map<String, String>> handleLangChain4j(dev.langchain4j.exception.LangChain4jException e) {
        log.error("调用 AI 服务失败", e);
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("error", "调用 AI 服务失败，请检查网络与 API 配置"));
    }

    /** AI 上游 HTTP 错误统一映射：按响应体关键字与状态码给出友好提示 */
    private ResponseEntity<Map<String, String>> mapAiHttpError(int status, String responseBody) {
        if (responseBody != null
                && (responseBody.contains("Arrearage") || responseBody.contains("overdue-payment"))) {
            log.warn("AI 服务账户欠费：status={}, body={}", status, responseBody);
            return ResponseEntity.status(HttpStatus.PAYMENT_REQUIRED)
                    .body(Map.of("error", "AI 服务账户已欠费，请先充值或切换到其他可用的视觉模型服务"));
        }

        if (status == 401 || status == 403) {
            log.warn("AI 服务鉴权失败：status={}, body={}", status, responseBody);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(Map.of("error", "AI 服务 API Key 无效或无权访问当前模型，请检查配置"));
        }
        if (status == 429) {
            log.warn("AI 服务请求受限：status={}, body={}", status, responseBody);
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("error", "AI 服务请求过于频繁或额度不足，请稍后重试"));
        }
        if (status == 400 && responseBody != null
                && responseBody.contains("image length and width")) {
            log.warn("作业图片尺寸不符合模型限制：body={}", responseBody);
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "图片尺寸过小或宽高比不符合模型限制，请上传更清晰、完整的作业照片"));
        }
        if (status == 404 && responseBody != null && responseBody.contains("model_not_supported")) {
            log.warn("AI 服务模型不受支持：status={}, body={}", status, responseBody);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(Map.of("error", "当前模型不支持图片理解或 OpenAI 兼容模式，请配置 qwen-vl 等视觉理解模型"));
        }

        log.warn("AI 服务拒绝请求：status={}, body={}", status, responseBody);
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("error", "AI 服务无法处理本次请求，请检查模型配置后重试"));
    }

    @ExceptionHandler(RestClientException.class)
    public ResponseEntity<Map<String, String>> handleRestClient(RestClientException e) {
        log.error("调用 AI 服务失败", e);
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("error", "调用 AI 服务失败，请检查网络与 API 配置"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> handleOther(Exception e) {
        log.error("服务器内部错误", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("error", "服务器开小差了：" + e.getMessage()));
    }
}