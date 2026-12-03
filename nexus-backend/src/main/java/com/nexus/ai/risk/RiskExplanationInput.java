package com.nexus.ai.risk;

import java.util.List;

/**
 * 风险解释输入。由 A 把规则命中的 DetectedRisk 映射过来；
 * 所有字段都是规则/事实已给出的内容，模型不得凭空补日期或金额。
 *
 * @param ruleCode    具体规则码，可带档位后缀（如 SUBSCRIPTION_EXPIRY_7D）
 * @param riskType    风险类型
 * @param level       等级 high/medium/low
 * @param title       规则标题
 * @param description 规则触发说明
 * @param facts       证据事实摘要
 */
public record RiskExplanationInput(String ruleCode, String riskType, String level, String title,
                                   String description, List<String> facts) {
}
