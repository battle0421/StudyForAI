package org.qwen.studyai.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Configuration
@EnableConfigurationProperties(AiProperties.class)
public class AppConfig {

    /** 用于 SSE 流式转发 AI 响应的线程池 */
    @Bean(destroyMethod = "shutdown")
    public ExecutorService aiExecutor() {
        return Executors.newCachedThreadPool();
    }
}