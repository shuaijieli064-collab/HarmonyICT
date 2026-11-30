package com.nexus.briefing.dto;

/**
 * 简报证据：factId 可跳事实详情，snippet 为证据字段快照。
 */
public record BriefingEvidence(Long factId, String snippet) {
}