package org.qwen.studyai.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.qwen.studyai.dto.ImageContent;
import org.qwen.studyai.dto.HomeworkReviewResponse;
import org.springframework.mock.web.MockMultipartFile;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HomeworkReviewServiceTest {

    private static final byte[] PNG_BYTES = {
            (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x01
    };

    private AiChatService chatService;
    private AiProviderManager providerManager;
    private HomeworkReviewService reviewService;

    @BeforeEach
    void setUp() {
        chatService = mock(AiChatService.class);
        providerManager = mock(AiProviderManager.class);
        reviewService = new HomeworkReviewService(chatService, providerManager);
    }

    @Test
    void reviewConvertsImageAndIncludesLearningContext() {
        MockMultipartFile image = new MockMultipartFile("images", "homework.png", "image/png", PNG_BYTES);
        when(chatService.chatWithImages(eq("bailian"), anyString(), anyString(), anyList()))
                .thenReturn("一、批改概况\n共 1 题，正确 1 题。");
        when(providerManager.resolveName("bailian")).thenReturn("bailian");

        HomeworkReviewResponse response = reviewService.review(
                new MockMultipartFile[]{image}, "bailian", "数学", "四年级", "重点讲解应用题");

        assertEquals("bailian", response.provider());
        assertTrue(response.result().contains("正确 1 题"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ImageContent>> imagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(chatService).chatWithImages(
                eq("bailian"),
                contains("小学作业批改老师"),
                contains("四年级"),
                imagesCaptor.capture());
        assertTrue(imagesCaptor.getValue().get(0).dataUrl().startsWith("data:image/png;base64,"));
    }

    @Test
    void rejectsMissingImages() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> reviewService.review(new MockMultipartFile[0], "bailian", "数学", "四年级", null));
        assertEquals("请至少上传一张作业图片", exception.getMessage());
    }

    @Test
    void rejectsTooManyImages() {
        MockMultipartFile image = new MockMultipartFile("images", "homework.png", "image/png", PNG_BYTES);
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> reviewService.review(new MockMultipartFile[]{image, image, image, image},
                        "bailian", "数学", "四年级", null));
        assertEquals("每次最多上传 3 张作业图片", exception.getMessage());
    }

    @Test
    void rejectsUnsupportedFileType() {
        MockMultipartFile image = new MockMultipartFile("images", "homework.gif", "image/gif", PNG_BYTES);
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> reviewService.review(new MockMultipartFile[]{image}, "bailian", "数学", "四年级", null));
        assertEquals("仅支持 JPEG、PNG 和 WebP 格式的图片", exception.getMessage());
    }

    @Test
    void rejectsFileWithInvalidImageSignature() {
        MockMultipartFile image = new MockMultipartFile("images", "fake.png", "image/png", new byte[]{1, 2, 3});
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> reviewService.review(new MockMultipartFile[]{image}, "bailian", "数学", "四年级", null));
        assertEquals("图片格式无效，请上传真实的 JPEG、PNG 或 WebP 图片", exception.getMessage());
    }

    @Test
    void rejectsFileLargerThanLimit() {
        MockMultipartFile image = new MockMultipartFile(
                "images", "large.png", "image/png", new byte[5 * 1024 * 1024 + 1]);
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> reviewService.review(new MockMultipartFile[]{image}, "bailian", "数学", "四年级", null));
        assertEquals("单张图片不能超过 5MB", exception.getMessage());
    }

    @Test
    void rejectsOverlongNote() {
        MockMultipartFile image = new MockMultipartFile("images", "homework.png", "image/png", PNG_BYTES);
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> reviewService.review(new MockMultipartFile[]{image}, "bailian", "数学", "四年级", "要".repeat(501)));
        assertEquals("批改要求不能超过 500 个字符", exception.getMessage());
    }

    @Test
    void rejectsEmptyAiResult() {
        MockMultipartFile image = new MockMultipartFile("images", "homework.png", "image/png", PNG_BYTES);
        when(chatService.chatWithImages(anyString(), anyString(), anyString(), anyList())).thenReturn(" ");

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> reviewService.review(new MockMultipartFile[]{image}, "bailian", "数学", "四年级", null));
        assertEquals("AI 没有返回批改结果，请稍后重试", exception.getMessage());
    }
}
