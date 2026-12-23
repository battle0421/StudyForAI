package org.qwen.studyai.service;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import net.dreamlu.mica.ai.ppocr.config.PPOcrV6Config;
import net.dreamlu.mica.ai.ppocr.engine.PPOcrV6Engine;
import net.dreamlu.mica.ai.ppocr.engine.PPOcrV6Result;
import org.qwen.studyai.dto.ImageContent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.util.Base64;
import java.util.List;

/**
 * 本地 OCR 服务：基于 mica-ppocr（PP-OCRv6 纯 Java ONNX 推理，零外部安装）先把作业图片
 * 识别为文字，再交给文本大模型批改，减少视觉模型调用。
 * 引擎懒加载：模型文件缺失、推理异常或识别文本过短时返回空串，
 * 由 HomeworkReviewService 自动降级回视觉模型流程，不阻断批改。
 */
@Slf4j
@Service
public class OcrService {

    private final boolean enabled;
    private final String modelDir;
    private final int intraOpThreads;
    private final int minTextLength;

    private volatile PPOcrV6Engine engine;
    /** 推理异常后置 true，避免每次批改重复尝试并刷屏日志 */
    private volatile boolean broken;
    private volatile boolean missingModelLogged;

    public OcrService(@Value("${studyai.ocr.enabled:true}") boolean enabled,
                      @Value("${studyai.ocr.model-dir:./backend/models/ppocr-v6/small}") String modelDir,
                      @Value("${studyai.ocr.intra-op-threads:4}") int intraOpThreads,
                      @Value("${studyai.ocr.min-text-length:30}") int minTextLength) {
        this.enabled = enabled;
        this.modelDir = modelDir;
        this.intraOpThreads = intraOpThreads;
        this.minTextLength = minTextLength;
    }

    /** 识别多页作业图片并按页拼接（含置信度过滤）；返回空串表示本地 OCR 不可用，调用方应降级视觉模型 */
    public String recognize(List<ImageContent> images) {
        if (!enabled || broken || images == null || images.isEmpty()) {
            return "";
        }
        PPOcrV6Engine current = engine();
        if (current == null) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < images.size(); i++) {
            byte[] bytes = decodeDataUrl(images.get(i).dataUrl());
            if (bytes == null) {
                log.info("作业图片第 {} 页无法解码，跳过本地 OCR", i + 1);
                return "";
            }
            try {
                List<PPOcrV6Result> results = current.run(bytes);
                StringBuilder page = new StringBuilder();
                for (PPOcrV6Result result : results) {
                    // 过滤低置信度文本行，避免把噪点当题目注入提示词
                    if (result.score() >= 0.5f && !result.text().isBlank()) {
                        page.append(result.text().trim()).append('\n');
                    }
                }
                text.append("【第").append(i + 1).append("页】\n").append(page).append('\n');
            } catch (Throwable e) {
                broken = true;
                log.warn("本地 OCR 推理失败，本次及后续批改将直接使用视觉模型：{}", e.getMessage());
                return "";
            }
        }
        String cleaned = text.toString().replaceAll("\n{3,}", "\n\n").trim();
        if (cleaned.replaceAll("\\s", "").length() < minTextLength) {
            log.info("本地 OCR 识别文本过短（不足 {} 字符），降级视觉模型，识别原文：\n{}", minTextLength, cleaned);
            return "";
        }
        log.info("本地 OCR 识别完成：{} 页共 {} 字符，识别结果如下：\n{}", images.size(), cleaned.length(), cleaned);
        return cleaned;
    }

    /** 懒加载 OCR 引擎：先校验模型三件套（det.onnx / rec.onnx / dict.txt），缺失只提示一次 */
    private PPOcrV6Engine engine() {
        PPOcrV6Engine current = engine;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (engine != null) {
                return engine;
            }
            File dir = resolveModelDir();
            File det = new File(dir, "det.onnx");
            File rec = new File(dir, "rec.onnx");
            File dict = new File(dir, "dict.txt");
            if (!det.exists() || !rec.exists() || !dict.exists()) {
                if (!missingModelLogged) {
                    missingModelLogged = true;
                    log.warn("本地 OCR 未就绪：{} 缺少 det.onnx/rec.onnx/dict.txt（可从 mica-ppocr 仓库 "
                            + "models/ppocr-v6 拷贝），批改将使用视觉模型；补全模型后重启即启用",
                            dir.getAbsolutePath());
                }
                return null;
            }
            try {
                engine = new PPOcrV6Engine(PPOcrV6Config.builder()
                        .detModelPath(det.getAbsolutePath())
                        .recModelPath(rec.getAbsolutePath())
                        .recCharDictPath(dict.getAbsolutePath())
                        .intraOpNumThreads(intraOpThreads)
                        .build());
                log.info("本地 OCR 引擎已初始化：modelDir={}, threads={}",
                        dir.getAbsolutePath(), intraOpThreads);
            } catch (Throwable e) {
                broken = true;
                log.warn("本地 OCR 引擎初始化失败，批改将使用视觉模型：{}", e.getMessage());
            }
            return engine;
        }
    }

    /** 相对路径基于进程工作目录，从项目根或 backend 目录启动时自动探测含三件套的目录 */
    private File resolveModelDir() {
        File configured = new File(modelDir);
        if (configured.isAbsolute() || hasModels(configured)) {
            return configured;
        }
        // 在配置目录基础上切换 backend/ 前缀：适配从项目根或 backend 目录两种启动方式
        String rel = modelDir.replace('\\', '/').replaceFirst("^\\./", "");
        File alt = rel.startsWith("backend/")
                ? new File(rel.substring("backend/".length()))
                : new File("backend", rel);
        return hasModels(alt) ? alt : configured;
    }

    private static boolean hasModels(File dir) {
        return new File(dir, "det.onnx").exists()
                && new File(dir, "rec.onnx").exists()
                && new File(dir, "dict.txt").exists();
    }

    /** 去掉 data URL 前缀还原图片字节 */
    private byte[] decodeDataUrl(String dataUrl) {
        if (dataUrl == null) {
            return null;
        }
        int comma = dataUrl.indexOf(',');
        if (comma < 0) {
            return null;
        }
        try {
            return Base64.getDecoder().decode(dataUrl.substring(comma + 1));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @PreDestroy
    public void shutdown() {
        PPOcrV6Engine current = engine;
        if (current != null) {
            try {
                current.close();
            } catch (Exception e) {
                log.warn("关闭本地 OCR 引擎失败：{}", e.getMessage());
            }
        }
    }
}
