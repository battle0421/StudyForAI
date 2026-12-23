package org.qwen.studyai.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    void returnsFriendlyMessageForArrearage() {
        String body = """
                {"error":{"message":"Access denied, please make sure your account is in good standing. \
                For details, see: https://help.aliyun.com/zh/model-studio/error-code#overdue-payment",\
                "type":"Arrearage","code":"Arrearage"}}
                """;
        HttpClientErrorException exception = HttpClientErrorException.create(
                HttpStatus.BAD_REQUEST, "Bad Request", HttpHeaders.EMPTY,
                body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);

        ResponseEntity<Map<String, String>> response = handler.handleHttpClientError(exception);

        assertEquals(HttpStatus.PAYMENT_REQUIRED, response.getStatusCode());
        assertTrue(response.getBody().get("error").contains("欠费"));
    }

    @Test
    void returnsFriendlyMessageForInvalidImageSize() {
        String body = """
                {"error":{"message":"<400> InternalError.Algo.InvalidParameter: The image length and width \
                do not meet the model restrictions.","code":"invalid_parameter_error"}}
                """;
        HttpClientErrorException exception = HttpClientErrorException.create(
                HttpStatus.BAD_REQUEST, "Bad Request", HttpHeaders.EMPTY,
                body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);

        ResponseEntity<Map<String, String>> response = handler.handleHttpClientError(exception);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertTrue(response.getBody().get("error").contains("图片尺寸过小"));
    }

    @Test
    void returnsFriendlyMessageForUnsupportedModel() {
        String body = "{\"error\":{\"message\":\"Unsupported model\",\"code\":\"model_not_supported\"}}";
        HttpClientErrorException exception = HttpClientErrorException.create(
                HttpStatus.NOT_FOUND, "Not Found", HttpHeaders.EMPTY,
                body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);

        ResponseEntity<Map<String, String>> response = handler.handleHttpClientError(exception);

        assertEquals(HttpStatus.BAD_GATEWAY, response.getStatusCode());
        assertTrue(response.getBody().get("error").contains("视觉理解模型"));
    }

    @Test
    void returnsFriendlyMessageForUnauthorized() {
        HttpClientErrorException exception = HttpClientErrorException.create(
                HttpStatus.UNAUTHORIZED, "Unauthorized", HttpHeaders.EMPTY,
                "{}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);

        ResponseEntity<Map<String, String>> response = handler.handleHttpClientError(exception);

        assertEquals(HttpStatus.BAD_GATEWAY, response.getStatusCode());
        assertTrue(response.getBody().get("error").contains("API Key"));
    }
}
