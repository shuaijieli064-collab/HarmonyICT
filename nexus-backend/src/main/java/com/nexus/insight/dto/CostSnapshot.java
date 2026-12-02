package com.nexus.insight.dto;

import java.math.BigDecimal;

/**
 * 推演前后量化快照（P1-1 扩展）：monthlyCost=月度支出，riskCount=未决风险数。
 */
public record CostSnapshot(BigDecimal monthlyCost, int riskCount) {
}