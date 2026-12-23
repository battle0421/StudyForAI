package org.qwen.studyai.controller;

import lombok.RequiredArgsConstructor;
import org.qwen.studyai.dto.PasswordRequest;
import org.qwen.studyai.dto.StudentRequest;
import org.qwen.studyai.dto.UserView;
import org.qwen.studyai.service.UserService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 学生账号管理接口（仅管理员，角色校验在 AuthInterceptor 中完成）。
 */
@RestController
@RequestMapping("/api/students")
@RequiredArgsConstructor
public class StudentController {

    private final UserService userService;

    @GetMapping
    public List<UserView> list() {
        return userService.listStudents();
    }

    /** 管理员创建学生账号（学号 + 初始密码） */
    @PostMapping
    public UserView create(@RequestBody StudentRequest request) {
        return userService.createStudent(request);
    }

    /** 更新学生信息，password 留空表示不修改密码 */
    @PutMapping("/{id}")
    public UserView update(@PathVariable long id, @RequestBody StudentRequest request) {
        return userService.updateStudent(id, request);
    }

    /** 删除学生，同时清理该学生的知识树数据 */
    @DeleteMapping("/{id}")
    public Map<String, String> delete(@PathVariable long id) {
        userService.deleteStudent(id);
        return Map.of("message", "学生已删除");
    }

    /** 管理员重置学生密码 */
    @PostMapping("/{id}/password")
    public Map<String, String> resetPassword(@PathVariable long id, @RequestBody PasswordRequest request) {
        userService.resetStudentPassword(id, request.newPassword());
        return Map.of("message", "密码已重置");
    }
}
