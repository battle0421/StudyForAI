package org.qwen.studyai.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.qwen.studyai.auth.CurrentUser;
import org.qwen.studyai.auth.JwtService;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

/**
 * 登录鉴权拦截器：校验 Bearer Token，注入当前用户请求属性；
 * /api/students/** 额外要求管理员角色。放行逻辑见 WebConfig 的 excludePathPatterns。
 */
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    /** 控制器通过 @RequestAttribute(AUTH_USER) 获取当前登录用户 */
    public static final String AUTH_USER = "authUser";

    private final JwtService jwtService;
    private final ObjectMapper objectMapper;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        String header = request.getHeader("Authorization");
        String token = header != null && header.startsWith("Bearer ") ? header.substring(7) : null;
        CurrentUser user = jwtService.verify(token).orElse(null);
        if (user == null) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "登录已过期，请重新登录");
            return false;
        }
        if (request.getRequestURI().startsWith("/api/students") && !user.isAdmin()) {
            reject(response, HttpServletResponse.SC_FORBIDDEN, "仅管理员可以管理学生账号");
            return false;
        }
        request.setAttribute(AUTH_USER, user);
        return true;
    }

    private void reject(HttpServletResponse response, int status, String message) throws Exception {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(Map.of("error", message)));
    }
}
