package org.qwen.studyai.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.qwen.studyai.dto.ChatMessage;
import org.qwen.studyai.dto.HomeworkReviewResponse;
import org.qwen.studyai.dto.ImageContent;
import org.qwen.studyai.repository.HomeworkReviewRepository;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HomeworkReviewServiceTest {

    private static final byte[] PNG_BYTES = {
            (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x01
    };

    private AiChatService chatService;
    private AiProviderManager providerManager;
    private KnowledgeNodeService nodeService;
    private HomeworkReviewRepository reviewRepository;
    private OcrService ocrService;
    private HomeworkReviewService reviewService;

    @BeforeEach
    void setUp() {
        chatService = mock(AiChatService.class);
        providerManager = mock(AiProviderManager.class);
        nodeService = mock(KnowledgeNodeService.class);
        reviewRepository = mock(HomeworkReviewRepository.class);
        ocrService = mock(OcrService.class);
        reviewService = new HomeworkReviewService(
                chatService, providerManager, nodeService, reviewRepository, ocrService, new ObjectMapper());
    }

    @Test
    void reviewParsesJsonAndPersistsStructuredResult() {
        MockMultipartFile image = new MockMultipartFile("images", "homework.png", "image/png", PNG_BYTES);
        when(providerManager.resolveName("bailian")).thenReturn("bailian");
        when(nodeService.listPoints(7L, "四年级", "下学期", "数学")).thenReturn(List.of(
                new KnowledgeNodeService.PointRef(101, 0, 0, 0, "Unit 1", "Lesson 1", "名词复数")));
        when(chatService.chatWithImages(eq("bailian"), anyString(), anyString(), anyList()))
                .thenReturn("""
                        {"summary":"注意名词复数变化。","items":[
                          {"seq":1,"result":"WRONG","question":"two ___ (box)","studentAnswer":"box",
                           "pointIds":[101],"explanation":"应为 boxes"}
                        ]}
                        """);
        when(reviewRepository.insertReview(anyLong(), anyString(), anyString(), anyString(), anyString(),
                any(), anyBoolean(), anyString(), anyInt(), anyInt(), anyInt(), anyInt())).thenReturn(5L);
        when(reviewRepository.insertItem(anyLong(), anyInt(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString())).thenReturn(10L);

        HomeworkReviewResponse response = reviewService.review(
                new MockMultipartFile[]{image}, "bailian", "数学", "四年级", "下学期", "重点讲解应用题", 7L);

        assertEquals(5L, response.reviewId());
        assertTrue(response.linked());
        assertEquals(1, response.wrongCount());
        assertEquals("注意名词复数变化。", response.summary());
        assertEquals(1, response.items().size());
        assertEquals(List.of(101L), response.items().get(0).points().stream()
                .map(org.qwen.studyai.dto.PointRefView::nodeId).toList());
        assertEquals(1, response.weakPoints().size());
        assertEquals("名词复数", response.weakPoints().get(0).name());

        // 知识点清单编号注入提示词，图片转 data URL
        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ImageContent>> imagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(chatService).chatWithImages(
                eq("bailian"),
                contains("小学作业批改老师"),
                promptCaptor.capture(),
                imagesCaptor.capture());
        assertTrue(promptCaptor.getValue().contains("[101]"));
        assertTrue(promptCaptor.getValue().contains("四年级"));
        assertTrue(imagesCaptor.getValue().get(0).dataUrl().startsWith("data:image/png;base64,"));

        verify(reviewRepository).insertItemNodes(5L, 10L, List.of(101L));
    }

    @Test
    void fallsBackToFreeTextWhenNoKnowledgeTree() {
        MockMultipartFile image = new MockMultipartFile("images", "homework.png", "image/png", PNG_BYTES);
        when(providerManager.resolveName("bailian")).thenReturn("bailian");
        when(nodeService.listPoints(anyLong(), any(), any(), any())).thenReturn(List.of());
        when(chatService.chatWithImages(anyString(), anyString(), anyString(), anyList()))
                .thenReturn("""
                        {"summary":"继续加油","items":[
                          {"seq":1,"result":"RIGHT","question":"1+1=2","studentAnswer":"2",
                           "chapter":"单元一","section":"加法","knowledge":"加法入门","explanation":"正确"}
                        ]}
                        """);
        when(reviewRepository.insertReview(anyLong(), anyString(), any(), any(), any(),
                any(), anyBoolean(), any(), anyInt(), anyInt(), anyInt(), anyInt())).thenReturn(6L);
        when(reviewRepository.insertItem(anyLong(), anyInt(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString())).thenReturn(11L);

        HomeworkReviewResponse response = reviewService.review(
                new MockMultipartFile[]{image}, "bailian", "数学", "四年级", "上学期", null, 7L);

        assertFalse(response.linked());
        assertEquals(1, response.rightCount());
        assertEquals("加法入门", response.items().get(0).knowledge());
        assertTrue(response.items().get(0).points().isEmpty());
    }

    @Test
    void usesLocalOcrTextBeforeCallingTextModel() {
        MockMultipartFile image = new MockMultipartFile("images", "homework.png", "image/png", PNG_BYTES);
        when(providerManager.resolveName("bailian")).thenReturn("bailian");
        when(nodeService.listPoints(7L, "四年级", "下学期", "数学")).thenReturn(List.of(
                new KnowledgeNodeService.PointRef(101, 0, 0, 0, "Unit 1", "Lesson 1", "名词复数")));
        when(ocrService.recognize(anyList())).thenReturn("【第1页】\n1. two ___ (box) 学生作答: box");
        when(chatService.chat(eq("bailian"), anyList())).thenReturn("""
                {"summary":"注意名词复数","items":[
                  {"seq":1,"result":"WRONG","question":"two ___ (box)","studentAnswer":"box",
                   "pointIds":[101],"explanation":"应为 boxes"}]}
                """);
        when(reviewRepository.insertReview(anyLong(), anyString(), anyString(), anyString(), anyString(),
                any(), anyBoolean(), anyString(), anyInt(), anyInt(), anyInt(), anyInt())).thenReturn(8L);
        when(reviewRepository.insertItem(anyLong(), anyInt(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString())).thenReturn(20L);

        HomeworkReviewResponse response = reviewService.review(
                new MockMultipartFile[]{image}, "bailian", "数学", "四年级", "下学期", null, 7L);

        assertEquals(8L, response.reviewId());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ChatMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(chatService).chat(eq("bailian"), messagesCaptor.capture());
        String userPrompt = messagesCaptor.getValue().stream()
                .filter(m -> "user".equals(m.role())).findFirst().orElseThrow().content();
        // OCR 文本与知识点清单编号均注入提示词，且不再调用视觉模型
        assertTrue(userPrompt.contains("two ___ (box)"));
        assertTrue(userPrompt.contains("[101]"));
        verify(chatService, never()).chatWithImages(anyString(), anyString(), anyString(), anyList());
    }

    @Test
    void fallsBackToVisionModelWhenOcrBasedCallFails() {
        MockMultipartFile image = new MockMultipartFile("images", "homework.png", "image/png", PNG_BYTES);
        when(providerManager.resolveName("bailian")).thenReturn("bailian");
        when(ocrService.recognize(anyList())).thenReturn("【第1页】\n1. 1+1=2 学生作答 2");
        when(chatService.chat(anyString(), anyList())).thenThrow(new RuntimeException("文本模型不可用"));
        when(chatService.chatWithImages(anyString(), anyString(), anyString(), anyList()))
                .thenReturn("""
                        {"summary":"继续加油","items":[
                          {"seq":1,"result":"RIGHT","question":"1+1=2","studentAnswer":"2",
                           "chapter":"单元一","section":"加法","knowledge":"加法入门","explanation":"正确"}]}
                        """);
        when(reviewRepository.insertReview(anyLong(), anyString(), any(), any(), any(),
                any(), anyBoolean(), any(), anyInt(), anyInt(), anyInt(), anyInt())).thenReturn(9L);
        when(reviewRepository.insertItem(anyLong(), anyInt(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString())).thenReturn(21L);

        HomeworkReviewResponse response = reviewService.review(
                new MockMultipartFile[]{image}, "bailian", "数学", "四年级", null, null, 7L);

        // OCR 文本批改失败后自动回退视觉模型，流程不阻断
        assertEquals(9L, response.reviewId());
        assertEquals(1, response.rightCount());
        verify(chatService).chatWithImages(anyString(), anyString(), anyString(), anyList());
    }

    @Test
    void rejectsMissingImages() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> reviewService.review(new MockMultipartFile[0], "bailian", "数学", "四年级", "上学期", null, 7L));
        assertEquals("请至少上传一张作业图片", exception.getMessage());
    }

    @Test
    void rejectsTooManyImages() {
        MockMultipartFile image = new MockMultipartFile("images", "homework.png", "image/png", PNG_BYTES);
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> reviewService.review(new MockMultipartFile[]{image, image, image, image},
                        "bailian", "数学", "四年级", "上学期", null, 7L));
        assertEquals("每次最多上传 3 张作业图片", exception.getMessage());
    }

    @Test
    void rejectsUnsupportedFileType() {
        MockMultipartFile image = new MockMultipartFile("images", "homework.gif", "image/gif", PNG_BYTES);
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> reviewService.review(new MockMultipartFile[]{image}, "bailian", "数学", "四年级", null, null, 7L));
        assertEquals("仅支持 JPEG、PNG 和 WebP 格式的图片", exception.getMessage());
    }

    @Test
    void rejectsFileWithInvalidImageSignature() {
        MockMultipartFile image = new MockMultipartFile("images", "fake.png", "image/png", new byte[]{1, 2, 3});
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> reviewService.review(new MockMultipartFile[]{image}, "bailian", "数学", "四年级", null, null, 7L));
        assertEquals("图片格式无效，请上传真实的 JPEG、PNG 或 WebP 图片", exception.getMessage());
    }

    @Test
    void rejectsFileLargerThanLimit() {
        MockMultipartFile image = new MockMultipartFile(
                "images", "large.png", "image/png", new byte[5 * 1024 * 1024 + 1]);
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> reviewService.review(new MockMultipartFile[]{image}, "bailian", "数学", "四年级", null, null, 7L));
        assertEquals("单张图片不能超过 5MB", exception.getMessage());
    }

    @Test
    void rejectsOverlongNote() {
        MockMultipartFile image = new MockMultipartFile("images", "homework.png", "image/png", PNG_BYTES);
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> reviewService.review(new MockMultipartFile[]{image}, "bailian", "数学", "四年级",
                        null, "要".repeat(501), 7L));
        assertEquals("批改要求不能超过 500 个字符", exception.getMessage());
    }

    @Test
    void rejectsEmptyAiResult() {
        MockMultipartFile image = new MockMultipartFile("images", "homework.png", "image/png", PNG_BYTES);
        when(providerManager.resolveName(any())).thenReturn("bailian");
        when(chatService.chatWithImages(anyString(), anyString(), anyString(), anyList())).thenReturn(" ");

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> reviewService.review(new MockMultipartFile[]{image}, "bailian", "数学", "四年级", null, null, 7L));
        assertEquals("AI 没有返回批改结果，请稍后重试", exception.getMessage());
    }
}
