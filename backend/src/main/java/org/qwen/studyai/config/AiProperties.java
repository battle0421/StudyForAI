package org.qwen.studyai.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI 服务配置，支持配置多个提供商并按名称切换。
 * 所有提供商均使用 OpenAI 兼容接口（/chat/completions）。
 */
@Data
@ConfigurationProperties(prefix = "studyai.ai")
public class AiProperties {

    /** 默认使用的提供商名称（对应 providers 下的 key） */
    private String defaultProvider = "bailian";

    /** 全局系统提示词，定义 AI 的教学角色 */
    private String systemPrompt = """
            你是一位耐心、亲切的小学学习辅导老师，名叫"小智"。
            你的学生是小学阶段的孩子，请遵守以下原则：
            1. 用简单易懂、生动有趣的语言讲解，多用生活中的例子和鼓励的话语；
            2. 采用引导式教学：不要直接给出答案，而是通过提问和提示一步步启发孩子思考；
            3. 如果孩子问的问题超出小学范围，用孩子能理解的方式简化讲解；
            4. 回答保持简短清晰，适当使用 emoji 让对话更亲切；
            5. 拒绝回答不适合儿童的内容，并温和地引导孩子回到学习话题。
            """;

    /** 提供商列表：key 为提供商名称 */
    private Map<String, Provider> providers = new LinkedHashMap<>();

    @Data
    public static class Provider {
        /** OpenAI 兼容接口地址，例如 https://dashscope.aliyuncs.com/compatible-mode/v1 */
        private String baseUrl;
        /** API Key，建议通过环境变量注入 */
        private String apiKey;
        /** 模型名称，例如 qwen-plus */
        private String model;
        /** 图片理解模型名称；为空表示该提供商不支持图片批改 */
        private String visionModel;
        /** 图片理解模型专用接口地址（如百炼专属 MaaS 工作空间端点）；为空时复用 base-url */
        private String visionBaseUrl;
        /** 是否启用提供商原生联网搜索（知识树生成时生效） */
        private boolean webSearchEnabled;
        /** 联网搜索协议：deepseek（官方工具）/ bailian（enable_search） */
        private String webSearchProtocol = "deepseek";
    }
}