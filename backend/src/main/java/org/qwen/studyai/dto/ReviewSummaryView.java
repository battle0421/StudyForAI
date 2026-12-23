package org.qwen.studyai.dto;

/**
 * 批改历史记录（列表页轻量视图）。
 *
 * @param id        批改记录 ID
 * @param subject   学科
 * @param grade     年级
 * @param semester  学期
 * @param provider  使用的 AI 服务
 * @param imageCount图片数
 * @param rightCount正确题数
 * @param wrongCount错误题数
 * @param unclearCount无法辨认题数
 * @param linked    是否已关联知识树
 * @param summary   整体评价
 * @param createdAt 批改时间
 */
public record ReviewSummaryView(
        long id,
        String subject,
        String grade,
        String semester,
        String provider,
        int imageCount,
        int rightCount,
        int wrongCount,
        int unclearCount,
        boolean linked,
        String summary,
        String createdAt) {
}
