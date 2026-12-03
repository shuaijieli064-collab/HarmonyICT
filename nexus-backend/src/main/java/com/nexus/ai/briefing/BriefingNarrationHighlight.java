package com.nexus.ai.briefing;

/**
 * 简报语言组织的输入项。由 A 把 BriefingHighlight 映射过来；
 * B 不依赖 A 的 DTO，保持 com.nexus.ai 包边界独立。
 *
 * @param ruleCode 规则结论标识，必须来自规则引擎或任务/到期口径，不能由模型生成
 * @param level    风险等级 high/medium/low
 * @param title    规则给出的结论标题
 * @param advice   规则给出的处置说明，可为空
 */
public record BriefingNarrationHighlight(String ruleCode, String level, String title, String advice) {
}
