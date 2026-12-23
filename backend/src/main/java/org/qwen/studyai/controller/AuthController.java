package org.qwen.studyai.controller;

import lombok.RequiredArgsConstructor;
import org.qwen.studyai.auth.CurrentUser;
import org.qwen.studyai.config.AuthInterceptor;
import org.qwen.studyai.dto.LoginRequest;
import org.qwen.studyai.dto.LoginResponse;
import org.qwen.studyai.dto.PasswordRequest;
import org.qwen.studyai.dto.ProfileRequest;
import org.qwen.studyai.dto.UserView;
import org.qwen.studyai.service.UserService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 登录与本人信息接口 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserService userService;

    /** 登录（唯一免鉴权接口）：成功返回 {token, user} */
    @PostMapping("/login")
    public LoginResponse login(@RequestBody LoginRequest request) {
        return userService.login(request.username(), request.password());
    }

    /** 获取当前登录用户信息（前端刷新页面时校验 Token 有效性） */
    @GetMapping("/me")
    public Map<String, UserView> me(@RequestAttribute(AuthInterceptor.AUTH_USER) CurrentUser user) {
        return Map.of("user", userService.findById(user.id()));
    }

    /** 修改本人资料（姓名/年级/地区/城市） */
    @PutMapping("/me")
    public Map<String, UserView> updateMe(@RequestAttribute(AuthInterceptor.AUTH_USER) CurrentUser user,
                                          @RequestBody ProfileRequest request) {
        return Map.of("user", userService.updateProfile(user.id(), request));
    }

    /** 本人修改密码 */
    @PostMapping("/me/password")
    public Map<String, String> changePassword(@RequestAttribute(AuthInterceptor.AUTH_USER) CurrentUser user,
                                              @RequestBody PasswordRequest request) {
        userService.changePassword(user.id(), request.oldPassword(), request.newPassword());
        return Map.of("message", "密码修改成功，下次请使用新密码登录");
    }
}
