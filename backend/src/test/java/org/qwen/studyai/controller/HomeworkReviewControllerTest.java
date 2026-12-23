package org.qwen.studyai.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.qwen.studyai.dto.HomeworkReviewResponse;
import org.qwen.studyai.exception.ApiExceptionHandler;
import org.qwen.studyai.service.HomeworkReviewService;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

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

    @BeforeEach
    void setUp() {
        reviewService = mock(HomeworkReviewService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new HomeworkReviewController(reviewService))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void returnsReviewResultForUploadedImage() throws Exception {
        MockMultipartFile image = new MockMultipartFile(
                "images", "homework.png", "image/png", new byte[]{1, 2, 3});
        when(reviewService.review(any(), eq("bailian"), eq("数学"), eq("四年级"), eq("重点讲解")))
                .thenReturn(new HomeworkReviewResponse("bailian", "批改完成"));

        mockMvc.perform(multipart("/api/review")
                        .file(image)
                        .param("provider", "bailian")
                        .param("subject", "数学")
                        .param("grade", "四年级")
                        .param("note", "重点讲解"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("bailian"))
                .andExpect(jsonPath("$.result").value("批改完成"));
    }
}
