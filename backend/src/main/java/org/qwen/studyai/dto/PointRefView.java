package org.qwen.studyai.dto;

/**
 * 知识点引用（批改题目关联到知识树节点的可跳转坐标）。
 *
 * @param nodeId       知识树节点稳定 ID
 * @param chapterIndex 章在知识树 JSON 中的下标
 * @param sectionIndex 节在章内的下标
 * @param pointIndex   知识点在节内的下标
 * @param name         知识点名称
 * @param path         单元 > 小节 > 知识点 展示路径
 */
public record PointRefView(
        long nodeId,
        int chapterIndex,
        int sectionIndex,
        int pointIndex,
        String name,
        String path) {
}
