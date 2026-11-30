package com.nexus.briefing.dto;

import java.util.List;

/**
 * 简报高亮项：ruleCode 必填（风险回指规则引擎结论；任务/到期事实使用 TASK_* / *_EXPIRY_* 口径）。
 * evidence 指向证据事实，供前端跳转。
 */
public record BriefingHighlight(String ruleCode, String level, String title, String advice,
                                List<BriefingEvidence> evidence) {
}