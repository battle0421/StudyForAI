package org.qwen.studyai.service;

import org.junit.jupiter.api.Test;
import org.qwen.studyai.dto.PointRefView;
import org.qwen.studyai.dto.ReviewItemView;
import org.qwen.studyai.dto.WeakPointView;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 批改结果 JSON 解析与薄弱点统计（不依赖 AI 与数据库）。 */
class HomeworkReviewParseTest {

    private final List<KnowledgeNodeService.PointRef> points = List.of(
            new KnowledgeNodeService.PointRef(101, 0, 0, 0, "Unit 1", "Lesson 1", "名词复数"),
            new KnowledgeNodeService.PointRef(102, 0, 1, 0, "Unit 1", "Lesson 2", "现在进行时"),
            new KnowledgeNodeService.PointRef(103, 1, 0, 0, "Unit 2", "Lesson 1", "时间问答"));

    @Test
    void parsesItemsAndDropsUnknownPointIds() {
        String json = """
                {"summary":"整体不错，注意时态。","items":[
                  {"seq":1,"result":"RIGHT","question":"There are two ___ (box).","studentAnswer":"boxes",
                   "pointIds":[101,999],"explanation":"复数加-es 正确"},
                  {"result":"错误","question":"He ___ (go) to school.","studentAnswer":"go",
                   "pointIds":[102],"explanation":"应为 goes"},
                  {"seq":3,"result":"?","question":"","studentAnswer":"","pointIds":[],"explanation":"模糊"}
                ]}
                """;
        HomeworkReviewService.ParsedReview parsed = HomeworkReviewService.parseReview(json, points);

        assertEquals("整体不错，注意时态。", parsed.summary());
        assertEquals(3, parsed.items().size());

        ReviewItemView first = parsed.items().get(0);
        assertEquals("RIGHT", first.result());
        assertEquals(List.of(101L), first.points().stream().map(PointRefView::nodeId).toList());
        assertEquals("Unit 1", first.chapter());
        assertEquals("Lesson 1", first.section());
        assertEquals("名词复数", first.knowledge());

        ReviewItemView second = parsed.items().get(1);
        assertEquals("WRONG", second.result());
        assertEquals(2, second.seq()); // 缺省 seq 自动递增

        ReviewItemView third = parsed.items().get(2);
        assertEquals("UNCLEAR", third.result());
        assertTrue(third.points().isEmpty());
    }

    @Test
    void freeTextModeKeepsChapterAndKnowledge() {
        String json = """
                {"summary":"继续加油","items":[
                  {"seq":1,"result":"RIGHT","question":"q","studentAnswer":"a",
                   "chapter":"Unit 3","section":"Weather","knowledge":"天气词汇","explanation":"ok"}
                ]}
                """;
        HomeworkReviewService.ParsedReview parsed = HomeworkReviewService.parseReview(json, List.of());
        ReviewItemView item = parsed.items().get(0);
        assertEquals("Unit 3", item.chapter());
        assertEquals("天气词汇", item.knowledge());
        assertTrue(item.points().isEmpty());
    }

    @Test
    void rejectsInvalidPayloads() {
        assertThrows(IllegalStateException.class,
                () -> HomeworkReviewService.parseReview("not json", points));
        assertThrows(IllegalStateException.class,
                () -> HomeworkReviewService.parseReview("{\"items\":[]}", points));
    }

    @Test
    void weakPointsRanksWrongItemsByCount() {
        String json = """
                {"summary":"s","items":[
                  {"seq":1,"result":"WRONG","question":"a","studentAnswer":"b","pointIds":[102],"explanation":"e"},
                  {"seq":2,"result":"WRONG","question":"c","studentAnswer":"d","pointIds":[102,101],"explanation":"e"},
                  {"seq":3,"result":"RIGHT","question":"e","studentAnswer":"f","pointIds":[103],"explanation":"e"}
                ]}
                """;
        List<WeakPointView> weak = HomeworkReviewService.weakPoints(HomeworkReviewService.parseReview(json, points).items());
        assertEquals(2, weak.size());
        assertEquals(102L, weak.get(0).nodeId());
        assertEquals(2, weak.get(0).wrongCount());
        assertEquals(101L, weak.get(1).nodeId());
    }
}
