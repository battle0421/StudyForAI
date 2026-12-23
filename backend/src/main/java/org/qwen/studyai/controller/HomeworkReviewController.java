package org.qwen.studyai.controller;

import lombok.RequiredArgsConstructor;
import org.qwen.studyai.auth.CurrentUser;
import org.qwen.studyai.config.AuthInterceptor;
import org.qwen.studyai.dto.HomeworkReviewResponse;
import org.qwen.studyai.dto.ReviewSummaryView;
import org.qwen.studyai.repository.HomeworkReviewRepository;
import org.qwen.studyai.service.HomeworkReviewService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/** 作业图片批改接口：批改结果结构化落库，并按学生提供历史查询。 */
@RestController
@RequestMapping("/api/review")
@RequiredArgsConstructor
public class HomeworkReviewController {

    private final HomeworkReviewService reviewService;
    private final HomeworkReviewRepository reviewRepository;

    /** 上传 1-3 张作业图片并批改，图片仅在内存中处理，不落盘。 */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public HomeworkReviewResponse review(
            @RequestAttribute(AuthInterceptor.AUTH_USER) CurrentUser user,
            @RequestParam("images") MultipartFile[] images,
            @RequestParam(value = "provider", required = false) String provider,
            @RequestParam(value = "subject", required = false) String subject,
            @RequestParam(value = "grade", required = false) String grade,
            @RequestParam(value = "semester", required = false) String semester,
            @RequestParam(value = "note", required = false) String note) {
        return reviewService.review(images, provider, subject, grade, semester, note, user.id());
    }

    /** 当前学生的最近批改历史（默认 20 条） */
    @GetMapping("/history")
    public List<ReviewSummaryView> history(@RequestAttribute(AuthInterceptor.AUTH_USER) CurrentUser user,
                                           @RequestParam(value = "limit", defaultValue = "20") int limit) {
        return reviewRepository.listByStudent(user.id(), Math.min(Math.max(limit, 1), 50));
    }

    /** 批改记录详情（含题目明细与知识点关联，仅本人可见） */
    @GetMapping("/{id}")
    public HomeworkReviewResponse detail(@RequestAttribute(AuthInterceptor.AUTH_USER) CurrentUser user,
                                         @PathVariable long id) {
        HomeworkReviewRepository.ReviewHeader header = reviewRepository.findHeader(id, user.id());
        if (header == null) {
            throw new IllegalArgumentException("批改记录不存在");
        }
        return reviewService.detail(header, reviewRepository.listItems(id), reviewRepository.itemNodeMap(id));
    }
}
