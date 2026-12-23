package org.qwen.studyai.dto;

/**
 * 本次批改中的薄弱知识点汇总（按错题关联次数排序）。
 *
 * @param name         知识点名称
 * @param path         单元 > 小节 > 知识点 展示路径
 * @param wrongCount   错题涉及次数
 * @param chapterIndex 章下标（用于跳转知识树定位）
 * @param sectionIndex 节下标
 * @param pointIndex   知识点下标
 * @param nodeId       节点 ID
 */
public record WeakPointView(
        long nodeId,
        String name,
        String path,
        int wrongCount,
        int chapterIndex,
        int sectionIndex,
        int pointIndex) {
}
