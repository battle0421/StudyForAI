package org.qwen.studyai.dto;

import java.util.List;

/**
 * 批改结果中的单题结构化数据。
 *
 * @param seq           题号
 * @param result        RIGHT（正确）/ WRONG（错误）/ UNCLEAR（无法辨认）
 * @param question      识别到的题干
 * @param studentAnswer 学生作答
 * @param chapter       所属单元名称快照
 * @param section       所属小节名称快照
 * @param knowledge     知识点名称（自由文本，兜底展示）
 * @param points        关联到知识树节点的知识点（可空列表）
 * @param explanation   简要解析
 */
public record ReviewItemView(
        int seq,
        String result,
        String question,
        String studentAnswer,
        String chapter,
        String section,
        String knowledge,
        List<PointRefView> points,
        String explanation) {
}
