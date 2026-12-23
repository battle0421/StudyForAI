package org.qwen.studyai.auth;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 基于纯 JDK 的轻量 JWT（HS256）实现，避免引入额外鉴权依赖。
 * Token 结构：base64url(header).base64url(payload).base64url(hmacSha256)
 */
@Slf4j
@Component
public class JwtService {

    private static final String HEADER = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));

    private final ObjectMapper objectMapper;
    private final byte[] secret;
    private final Duration ttl;

    public JwtService(ObjectMapper objectMapper,
                      @Value("${studyai.auth.jwt-secret:studyai-dev-jwt-secret-change-in-prod}") String secret,
                      @Value("${studyai.auth.token-ttl:7d}") Duration ttl) {
        this.objectMapper = objectMapper;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.ttl = ttl;
    }

    /** 为登录成功的用户签发 Token */
    public String issue(CurrentUser user) {
        long now = System.currentTimeMillis() / 1000;
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("uid", user.id());
        claims.put("username", user.username());
        claims.put("role", user.role());
        claims.put("name", user.displayName() == null ? "" : user.displayName());
        claims.put("iat", now);
        claims.put("exp", now + ttl.toSeconds());
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(objectMapper.writeValueAsBytes(claims));
        String signingInput = HEADER + "." + payload;
        return signingInput + "." + sign(signingInput);
    }

    /** 校验签名与有效期，通过则返回用户信息，任何一步失败均返回空 */
    public Optional<CurrentUser> verify(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return Optional.empty();
        }
        String expected = sign(parts[0] + "." + parts[1]);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                parts[2].getBytes(StandardCharsets.UTF_8))) {
            return Optional.empty();
        }
        try {
            JsonNode claims = objectMapper.readTree(Base64.getUrlDecoder().decode(parts[1]));
            if (claims.path("exp").asLong(0) < System.currentTimeMillis() / 1000) {
                return Optional.empty();
            }
            return Optional.of(new CurrentUser(
                    claims.path("uid").asLong(),
                    claims.path("username").asString(""),
                    claims.path("role").asString(""),
                    claims.path("name").asString("")));
        } catch (Exception e) {
            log.debug("JWT payload 解析失败：{}", e.getMessage());
            return Optional.empty();
        }
    }

    private String sign(String signingInput) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("签发 JWT 失败", e);
        }
    }
}
