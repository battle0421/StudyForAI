package org.qwen.studyai.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.qwen.studyai.auth.CurrentUser;
import org.qwen.studyai.auth.JwtService;
import org.qwen.studyai.auth.PasswordHasher;
import org.qwen.studyai.dto.LoginResponse;
import org.qwen.studyai.dto.ProfileRequest;
import org.qwen.studyai.dto.StudentRequest;
import org.qwen.studyai.dto.UserView;
import org.qwen.studyai.exception.AuthenticationException;
import org.qwen.studyai.repository.HomeworkReviewRepository;
import org.qwen.studyai.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 用户与登录服务：管理员+学生两种角色，管理员创建学生账号。
 * 密码使用 PBKDF2 加盐哈希，登录颁发 JWT。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("[a-zA-Z0-9_]{3,32}");
    private static final int MIN_PASSWORD_LENGTH = 6;

    private final UserRepository userRepository;
    private final JwtService jwtService;
    private final KnowledgeTreeService knowledgeTreeService;
    private final HomeworkReviewRepository homeworkReviewRepository;

    @Value("${studyai.auth.admin-username:admin}")
    private String adminUsername;

    @Value("${studyai.auth.admin-password:admin123}")
    private String adminPassword;

    /** 首次启动时初始化默认管理员账号 */
    @EventListener(ApplicationReadyEvent.class)
    public void ensureDefaultAdmin() {
        try {
            if (userRepository.countByRole("ADMIN") == 0) {
                userRepository.create(adminUsername, PasswordHasher.hash(adminPassword),
                        "ADMIN", "管理员", "", "", "");
                log.info("已初始化默认管理员账号：username={}, password={}，请尽快修改密码", adminUsername, adminPassword);
            }
        } catch (Exception e) {
            log.error("初始化默认管理员账号失败：{}", e.getMessage(), e);
        }
    }

    public LoginResponse login(String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new AuthenticationException("请输入账号和密码");
        }
        UserRepository.UserAccount account = userRepository.findByUsername(username.trim());
        if (account == null || !account.enabled() || !PasswordHasher.verify(password, account.passwordHash())) {
            throw new AuthenticationException("账号或密码错误");
        }
        CurrentUser principal = new CurrentUser(
                account.id(), account.username(), account.role(), account.displayName());
        return new LoginResponse(jwtService.issue(principal), account.toView());
    }

    public UserView findById(long id) {
        UserRepository.UserAccount account = userRepository.findById(id);
        if (account == null) {
            throw new IllegalArgumentException("用户不存在");
        }
        return account.toView();
    }

    public List<UserView> listStudents() {
        return userRepository.listStudents();
    }

    public UserView createStudent(StudentRequest request) {
        String username = request.username() == null ? "" : request.username().trim();
        if (!USERNAME_PATTERN.matcher(username).matches()) {
            throw new IllegalArgumentException("账号只能包含字母、数字、下划线，长度 3~32 位");
        }
        if (request.password() == null || request.password().length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalArgumentException("初始密码至少 " + MIN_PASSWORD_LENGTH + " 位");
        }
        if (userRepository.findByUsername(username) != null) {
            throw new IllegalArgumentException("账号「" + username + "」已存在");
        }
        String displayName = blankTo(request.displayName(), username);
        return userRepository.create(username, PasswordHasher.hash(request.password()), "STUDENT",
                displayName, safe(request.grade()), safe(request.region()), safe(request.city())).toView();
    }

    /** 管理员更新学生信息；password 留空表示不修改密码 */
    public UserView updateStudent(long id, StudentRequest request) {
        requireStudent(id);
        String displayName = blankTo(request.displayName(), userRepository.findById(id).displayName());
        userRepository.updateProfile(id, displayName, safe(request.grade()),
                safe(request.region()), safe(request.city()));
        if (request.password() != null && !request.password().isBlank()) {
            validateNewPassword(request.password());
            userRepository.updatePassword(id, PasswordHasher.hash(request.password()));
        }
        return findById(id);
    }

    /** 删除学生，同时清空该学生的知识树（MySQL + Redis + 节点）与批改历史 */
    public void deleteStudent(long id) {
        requireStudent(id);
        int cleared = knowledgeTreeService.clearCache(id);
        homeworkReviewRepository.deleteByStudent(id);
        userRepository.delete(id);
        log.info("已删除学生 id={}，同步清理知识树 {} 条及其批改历史", id, cleared);
    }

    /** 管理员重置学生密码 */
    public void resetStudentPassword(long id, String newPassword) {
        requireStudent(id);
        validateNewPassword(newPassword);
        userRepository.updatePassword(id, PasswordHasher.hash(newPassword));
    }

    /** 学生（或管理员）修改本人资料 */
    public UserView updateProfile(long id, ProfileRequest request) {
        UserRepository.UserAccount account = userRepository.findById(id);
        if (account == null) {
            throw new IllegalArgumentException("用户不存在");
        }
        userRepository.updateProfile(id,
                blankTo(request.displayName(), account.displayName()),
                blankTo(request.grade(), account.grade()),
                blankTo(request.region(), account.region()),
                blankTo(request.city(), account.city()));
        return findById(id);
    }

    /** 本人修改密码（需验证原密码） */
    public void changePassword(long id, String oldPassword, String newPassword) {
        UserRepository.UserAccount account = userRepository.findById(id);
        if (account == null || !PasswordHasher.verify(nullToEmpty(oldPassword), account.passwordHash())) {
            throw new AuthenticationException("原密码不正确");
        }
        validateNewPassword(newPassword);
        userRepository.updatePassword(id, PasswordHasher.hash(newPassword));
    }

    private void requireStudent(long id) {
        UserRepository.UserAccount account = userRepository.findById(id);
        if (account == null) {
            throw new IllegalArgumentException("学生不存在");
        }
        if (!"STUDENT".equals(account.role())) {
            throw new IllegalArgumentException("不允许对管理员账号执行该操作");
        }
    }

    private void validateNewPassword(String newPassword) {
        if (newPassword == null || newPassword.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalArgumentException("新密码至少 " + MIN_PASSWORD_LENGTH + " 位");
        }
    }

    private String safe(String value) {
        return value == null ? "" : value.trim();
    }

    private String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? nullToEmpty(fallback) : value.trim();
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
