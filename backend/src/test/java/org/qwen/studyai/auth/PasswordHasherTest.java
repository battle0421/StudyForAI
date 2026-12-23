package org.qwen.studyai.auth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordHasherTest {

    @Test
    void hashesAreSaltedAndVerifiable() {
        String first = PasswordHasher.hash("secret123");
        String second = PasswordHasher.hash("secret123");
        assertNotEquals(first, second, "相同密码两次哈希结果应不同（随机盐）");

        assertTrue(PasswordHasher.verify("secret123", first));
        assertTrue(PasswordHasher.verify("secret123", second));
        assertFalse(PasswordHasher.verify("wrong-password", first));
    }

    @Test
    void rejectsMalformedStoredHash() {
        assertFalse(PasswordHasher.verify("any", "plain-text"));
        assertFalse(PasswordHasher.verify("any", "pbkdf2:1000:salt"));
        assertFalse(PasswordHasher.verify("any", null));
    }

    @Test
    void verifiesUnicodePassword() {
        String stored = PasswordHasher.hash("密码测试123");
        assertTrue(PasswordHasher.verify("密码测试123", stored));
        assertFalse(PasswordHasher.verify("密码测试1234", stored));
    }
}
