package org.qwen.studyai.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.qwen.studyai.auth.CurrentUser;
import org.qwen.studyai.config.AuthInterceptor;
import org.qwen.studyai.dto.HomeworkReviewResponse;
import org.qwen.studyai.exception.ApiExceptionHandler;
import org.qwen.studyai.repository.HomeworkReviewRepository;
import org.qwen.studyai.service.HomeworkReviewService;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HomeworkReviewControllerTest {

    private HomeworkReviewService reviewService;
    private MockMvc mockMvc;

    private static final CurrentUser STUDENT = new CurrentUser(7L, "xiaoming", "STUDENT", "小明");

    @BeforeEach
    void setUp() {
        reviewService = mock(HomeworkReviewService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new HomeworkReviewController(reviewService, mock(HomeworkReviewRepository.class)))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void returnsStructuredReviewResultForUploadedImage() throws Exception {
        MockMultipartFile image = new MockMultipartFile(
                "images", "homework.png", "image/png", new byte[]{1, 2, 3});
        when(reviewService.review(any(), eq("bailian"), eq("数学"), eq("四年级"), eq("下学期"), eq("重点讲解"), eq(7L)))
                .thenReturn(new HomeworkReviewResponse(5L, "bailian", true, "整体不错",
                        List.of(), List.of(), 3, 1, 0));

        mockMvc.perform(multipart("/api/review")
                        .file(image)
                        .param("provider", "bailian")
                        .param("subject", "数学")
                        .param("grade", "四年级")
                        .param("semester", "下学期")
                        .param("note", "重点讲解")
                        .requestAttr(AuthInterceptor.AUTH_USER, STUDENT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("bailian"))
                .andExpect(jsonPath("$.reviewId").value(5))
                .andExpect(jsonPath("$.linked").value(true))
                .andExpect(jsonPath("$.summary").value("整体不错"));
    }
}
