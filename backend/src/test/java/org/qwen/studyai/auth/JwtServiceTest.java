package org.qwen.studyai.auth;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtServiceTest {

    private final JwtService jwtService =
            new JwtService(new ObjectMapper(), "unit-test-secret", Duration.ofHours(1));

    @Test
    void issueAndVerifyRoundTrip() {
        CurrentUser user = new CurrentUser(7, "xiaoming", "STUDENT", "小明");
        String token = jwtService.issue(user);

        Optional<CurrentUser> verified = jwtService.verify(token);
        assertTrue(verified.isPresent());
        assertEquals(user, verified.get());
    }

    @Test
    void rejectsTamperedPayload() {
        String token = jwtService.issue(new CurrentUser(7, "xiaoming", "STUDENT", "小明"));
        String[] parts = token.split("\\.");
        String forged = parts[0] + "." + java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"uid\":7,\"username\":\"x\",\"role\":\"ADMIN\",\"name\":\"\",\"exp\":99999999999}"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)) + "." + parts[2];

        assertTrue(jwtService.verify(forged).isEmpty());
    }

    @Test
    void rejectsGarbageToken() {
        assertTrue(jwtService.verify(null).isEmpty());
        assertTrue(jwtService.verify("").isEmpty());
        assertTrue(jwtService.verify("not-a-token").isEmpty());
    }

    @Test
    void rejectsExpiredToken() {
        JwtService expired = new JwtService(new ObjectMapper(), "unit-test-secret", Duration.ofSeconds(-10));
        String token = expired.issue(new CurrentUser(1, "admin", "ADMIN", "管理员"));
        assertTrue(expired.verify(token).isEmpty());
    }
}
