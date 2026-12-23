package org.qwen.studyai.controller;

import lombok.RequiredArgsConstructor;
import org.qwen.studyai.dto.HomeworkReviewResponse;
import org.qwen.studyai.service.HomeworkReviewService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 作业图片批改接口。 */
@RestController
@RequestMapping("/api/review")
@RequiredArgsConstructor
public class HomeworkReviewController {

    private final HomeworkReviewService reviewService;

    /** 上传 1-3 张作业图片并进行批改，图片仅在内存中处理，不落盘。 */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public HomeworkReviewResponse review(
            @RequestParam("images") MultipartFile[] images,
            @RequestParam(value = "provider", required = false) String provider,
            @RequestParam(value = "subject", required = false) String subject,
            @RequestParam(value = "grade", required = false) String grade,
            @RequestParam(value = "note", required = false) String note) {
        return reviewService.review(images, provider, subject, grade, note);
    }
}
