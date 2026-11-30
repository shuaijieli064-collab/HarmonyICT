package com.nexus.briefing.dto;

import java.util.List;

/**
 * 主动简报响应（P1-1，契约见 docs/final-version-sprint.md）。
 * summary 为模板组织（降级口径），每条 highlight 均带 rule_code 可回指规则结论。
 */
public record BriefingResponse(String type, String generatedAt, String summary,
                               List<BriefingHighlight> highlights) {
}