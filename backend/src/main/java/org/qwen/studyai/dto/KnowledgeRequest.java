package org.qwen.studyai.dto;

/**
 * 教材知识树生成请求。
 *
 * @param provider AI 提供商名称，为空时使用默认提供商
 * @param region   省份 / 地区（如 全国通用 / 上海 / 江苏）
 * @param city     城市（如 杭州 / 南京；为空时按全省或不限处理）
 * @param grade    年级（如 三年级 / 七年级）
 * @param semester 学期（上学期 / 下学期）
 * @param subject  学科（如 数学 / 语文）
 * @param edition  教材版本（如 人教版 / 苏教版）
 * @param year     教材年份（如 2026年，对应该年份现行使用的最新修订版；为空时按最新版）
 * @param refresh  为 true 时忽略缓存强制重新生成（可为空，缺省视为 false）
 */
public record KnowledgeRequest(
        String provider,
        String region,
        String city,
        String grade,
        String semester,
        String subject,
        String edition,
        String year,
        Boolean refresh) {

    /** 是否要求强制刷新（null 安全，缺省视为 false） */
    public boolean refreshRequested() {
        return Boolean.TRUE.equals(refresh);
    }
}