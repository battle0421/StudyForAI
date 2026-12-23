package org.qwen.studyai.service;

import lombok.RequiredArgsConstructor;
import org.qwen.studyai.dto.ImageContent;
import org.qwen.studyai.dto.HomeworkReviewResponse;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/** 作业图片批改服务：校验图片、组装提示词并调用视觉模型。 */
@Service
@RequiredArgsConstructor
public class HomeworkReviewService {

    private static final int MAX_IMAGES = 3;
    private static final long MAX_FILE_SIZE = 5 * 1024 * 1024;
    private static final long MAX_REQUEST_SIZE = 10 * 1024 * 1024;

    private static final String SYSTEM_PROMPT = """
            你是一位经验丰富的小学作业批改老师。请仔细阅读学生上传的作业图片，逐题完成批改。

            工作流程（必须严格遵守）：
            第一步：仔细观察图片，逐字转录每道题的题目内容（包括选项、填空等）。
            第二步：识别学生在每道题上的实际作答（选项字母、填写的单词、算式结果等）。
            第三步：自己先判断正确答案，再与学生作答对比。

            输出原则：
            1. 每道题必须写出“题目”和“学生作答”两列，不能省略或笼统带过。
            2. 判断结果用"✓正确"/"✗错误"/"?无法辨认"标注。
            3. 每题给一句简要解析，说明为什么对或为什么错，核心思路即可。
            4. 标注该题对应的教材单元和章节，以及涉及的具体知识点。
            5. 图片模糊、被遮挡或无法辨认的内容要明确说明，绝对不要编造题目或答案。
            6. 如果看不清学生写的什么，就写"?无法辨认"，不要猜测。
            7. 使用简洁清晰的纯文本，不要使用 Markdown 符号、表格或代码块。
            8. 最后给出2-3句整体学习建议，语气正面、鼓励为主。
            """;

    private final AiChatService chatService;
    private final AiProviderManager providerManager;

    public HomeworkReviewResponse review(MultipartFile[] images, String provider, String subject,
                                         String grade, String note) {
        List<ImageContent> imageContents = validateAndConvert(images);
        validateText("年级", grade, 20);
        validateText("学科", subject, 30);
        validateText("批改要求", note, 500);

        String prompt = """
                请批改下面上传的作业图片，共 %d 页。
                年级：%s
                学科：%s
                其他要求：%s

                严格按以下格式逐题输出，每道题占一行，用竖线分隔各列：

                【批改结果】
                题号 | 对错 | 题目 | 学生作答 | 单元·章节 | 知识点 | 简要解析

                示例：
                1 | ✓正确 | What time is it? ___ 7 o'clock. (A.it's B.is C.it) | B | Unit 2·What time is it | 时间问答 | 答对了，"It's 7 o'clock"对应图示
                2 | ✗错误 | I ___ up at 6:30 every day. (A.get B.gets C.getting) | A | Unit 2·What time is it | 动词形式 | 正确应为B，主语I用get，但此处考查第三人称单数
                3 | ?无法辨认 | What do you wear when it's cold? | - | Unit 3·Weather | 天气词汇 | 图片该区域模糊，无法看清作答

                注意：
                - "题目"列写出识别到的题干（可缩写，保留关键信息即可）
                - "学生作答"列必须写出学生实际填写/选择的内容（选项字母、单词、数字等）
                - "简要解析"用1句话说明对错依据或核心思路
                - 每道题都要有解析，不仅仅是错题

                【学习建议】
                2-3句，指出薄弱知识点，给出针对性练习方向，最后鼓励一句。
                """.formatted(imageContents.size(),
                displayValue(grade, "未指定"),
                displayValue(subject, "未指定"),
                displayValue(note, "无"));

        String result = chatService.chatWithImages(provider, SYSTEM_PROMPT, prompt, imageContents);
        if (!StringUtils.hasText(result)) {
            throw new IllegalStateException("AI 没有返回批改结果，请稍后重试");
        }
        return new HomeworkReviewResponse(providerManager.resolveName(provider), result.strip());
    }

    private List<ImageContent> validateAndConvert(MultipartFile[] images) {
        if (images == null || images.length == 0) {
            throw new IllegalArgumentException("请至少上传一张作业图片");
        }
        if (images.length > MAX_IMAGES) {
            throw new IllegalArgumentException("每次最多上传 " + MAX_IMAGES + " 张作业图片");
        }

        List<ImageContent> contents = new ArrayList<>();
        long totalSize = 0;
        for (MultipartFile image : images) {
            if (image == null || image.isEmpty()) {
                throw new IllegalArgumentException("存在空的图片文件，请重新选择");
            }
            if (image.getSize() > MAX_FILE_SIZE) {
                throw new IllegalArgumentException("单张图片不能超过 5MB");
            }
            totalSize += image.getSize();
            if (totalSize > MAX_REQUEST_SIZE) {
                throw new IllegalArgumentException("每次上传的图片总大小不能超过 10MB");
            }

            String mimeType = normalizeMimeType(image.getContentType());
            byte[] bytes;
            try {
                bytes = image.getBytes();
            } catch (IOException e) {
                throw new IllegalArgumentException("读取图片失败，请重新上传", e);
            }
            if (!hasValidSignature(bytes, mimeType)) {
                throw new IllegalArgumentException("图片格式无效，请上传真实的 JPEG、PNG 或 WebP 图片");
            }
            String dataUrl = "data:" + mimeType + ";base64," + Base64.getEncoder().encodeToString(bytes);
            contents.add(new ImageContent(mimeType, dataUrl));
        }
        return contents;
    }

    private String normalizeMimeType(String contentType) {
        if (contentType == null) {
            throw new IllegalArgumentException("无法识别图片格式，请上传 JPEG、PNG 或 WebP 图片");
        }
        String mimeType = contentType.toLowerCase(Locale.ROOT);
        if ("image/jpg".equals(mimeType)) {
            return "image/jpeg";
        }
        if (!List.of("image/jpeg", "image/png", "image/webp").contains(mimeType)) {
            throw new IllegalArgumentException("仅支持 JPEG、PNG 和 WebP 格式的图片");
        }
        return mimeType;
    }

    private boolean hasValidSignature(byte[] bytes, String mimeType) {
        return switch (mimeType) {
            case "image/jpeg" -> bytes.length >= 3
                    && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8 && (bytes[2] & 0xff) == 0xff;
            case "image/png" -> bytes.length >= 8
                    && (bytes[0] & 0xff) == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4e && bytes[3] == 0x47
                    && bytes[4] == 0x0d && bytes[5] == 0x0a && bytes[6] == 0x1a && bytes[7] == 0x0a;
            case "image/webp" -> bytes.length >= 12
                    && bytes[0] == 0x52 && bytes[1] == 0x49 && bytes[2] == 0x46 && bytes[3] == 0x46
                    && bytes[8] == 0x57 && bytes[9] == 0x45 && bytes[10] == 0x42 && bytes[11] == 0x50;
            default -> false;
        };
    }

    private void validateText(String field, String value, int maxLength) {
        if (value != null && value.trim().length() > maxLength) {
            throw new IllegalArgumentException(field + "不能超过 " + maxLength + " 个字符");
        }
    }

    private String displayValue(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }
}
