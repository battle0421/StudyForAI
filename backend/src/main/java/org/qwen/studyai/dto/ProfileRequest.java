package org.qwen.studyai.dto;

/** 用户自助维护个人资料请求（姓名/年级/地区/城市） */
public record ProfileRequest(
        String displayName,
        String grade,
        String region,
        String city) {
}
