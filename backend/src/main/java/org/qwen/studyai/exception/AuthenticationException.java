package org.qwen.studyai.exception;

/** 登录认证失败（账号密码错误或账号被禁用），统一返回 401 */
public class AuthenticationException extends RuntimeException {

    public AuthenticationException(String message) {
        super(message);
    }
}
