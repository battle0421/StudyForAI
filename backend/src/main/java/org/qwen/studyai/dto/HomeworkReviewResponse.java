package org.qwen.studyai.dto;

import java.util.List;

/**
 * 作业批改结构化响应：逐题结果 + 知识点关联 + 薄弱点汇总。
 *
 * @param reviewId  落库后的批改记录 ID（落库失败时为 null）
 * @param provider  使用的 AI 服务名
 * @param linked    本次批改是否关联到了学生的知识树
 * @param summary   整体评价与学习建议
 * @param items     逐题批改结果
 * @param weakPoints错题涉及最多的薄弱知识点（前 3 个）
 * @param rightCount 正确题数
 * @param wrongCount 错误题数
 * @param unclearCount 无法辨认题数
 */
public record HomeworkReviewResponse(
        Long reviewId,
        String provider,
        boolean linked,
        String summary,
        List<ReviewItemView> items,
        List<WeakPointView> weakPoints,
        int rightCount,
        int wrongCount,
        int unclearCount) {
}
