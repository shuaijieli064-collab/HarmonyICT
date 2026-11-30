package com.nexus.insight.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.nexus.common.exception.BizException;
import com.nexus.common.result.ResultCode;
import com.nexus.insight.dto.CostSnapshot;
import com.nexus.insight.dto.SimulationImpact;
import com.nexus.insight.dto.SimulationMonth;
import com.nexus.insight.dto.SimulationRequest;
import com.nexus.insight.dto.SimulationResponse;
import com.nexus.insight.dto.SimulationTimelineEvent;
import com.nexus.insight.service.DecisionSimulationService;
import com.nexus.risk.entity.WorldRisk;
import com.nexus.risk.mapper.WorldRiskMapper;
import com.nexus.world.entity.WorldEntity;
import com.nexus.world.entity.WorldFact;
import com.nexus.world.mapper.WorldEntityMapper;
import com.nexus.world.mapper.WorldFactMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 假设推演实现（P1）：基于订阅类实体事实做 12 个月沙盘投影。
 * 假设性风险使用 SIM_* 前缀（不落库），阈值与规则引擎同源（30 天分级）。
 * P1-1 扩展：场景支持 cancel/keep/delay_goal/increase_budget，输出 before/after、
 * monthlySaving、risksRemoved、timeline 量化对比（口径见 docs/final-version-sprint.md）。
 */
@Service
public class DecisionSimulationServiceImpl implements DecisionSimulationService {

    private static final int MONTHS = 12;
    private static final int DELAY_MONTHS = 3;
    private static final DateTimeFormatter MONTH_LABEL_FMT = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final List<String> SCENARIOS = List.of("cancel", "keep", "delay_goal", "increase_budget");

    private final WorldEntityMapper entityMapper;
    private final WorldFactMapper factMapper;
    private final WorldRiskMapper riskMapper;

    public DecisionSimulationServiceImpl(WorldEntityMapper entityMapper, WorldFactMapper factMapper,
                                         WorldRiskMapper riskMapper) {
        this.entityMapper = entityMapper;
        this.factMapper = factMapper;
        this.riskMapper = riskMapper;
    }

    @Override
    public SimulationResponse simulate(Long userId, SimulationRequest request) {
        String scenario = request.scenario();
        if (!SCENARIOS.contains(scenario)) {
            throw new BizException(ResultCode.PARAM_INVALID,
                    "scenario 仅支持 cancel、keep、delay_goal 或 increase_budget");
        }

        WorldEntity entity = entityMapper.selectById(request.entityId());
        if (entity == null || !userId.equals(entity.getUserId())
                || (entity.getStatus() != null && entity.getStatus() != 1)) {
            throw new BizException(ResultCode.WORLD_ENTITY_NOT_FOUND);
        }

        Map<String, WorldFact> facts = loadActiveFactsBySubject(userId, entity.getId());
        WorldFact priceFact = facts.get("subscription_price");
        if (priceFact == null || priceFact.getNormalizedValue() == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "该实体缺少 subscription_price 事实，无法推演");
        }
        BigDecimal price;
        try {
            price = new BigDecimal(priceFact.getNormalizedValue());
        } catch (NumberFormatException e) {
            throw new BizException(ResultCode.PARAM_INVALID, "subscription_price 事实不是有效数值");
        }

        String cycle = factValue(facts, "subscription_cycle", "monthly");
        boolean autoRenew = !"false".equalsIgnoreCase(factValue(facts, "auto_renew", "true"));
        BigDecimal budgetLimit = parseOrNull(factValue(facts, "budget_limit", null));

        List<WorldRisk> openRisks = riskMapper.selectList(new LambdaQueryWrapper<WorldRisk>()
                .eq(WorldRisk::getUserId, userId)
                .eq(WorldRisk::getEntityId, entity.getId())
                .ne(WorldRisk::getStatus, "resolved"));
        CostSnapshot before = new CostSnapshot(price, openRisks.size());

        List<SimulationMonth> months = new ArrayList<>();
        List<SimulationImpact> resolvedRisks = new ArrayList<>();
        List<SimulationImpact> introducedRisks = new ArrayList<>();
        List<SimulationTimelineEvent> timeline = new ArrayList<>();
        List<String> rationale = new ArrayList<>();
        rationale.add("价格取自事实 subscription_price = " + price.toPlainString()
                + (priceFact.getUnit() == null ? "" : " " + priceFact.getUnit()));
        rationale.add("订阅周期取自事实 subscription_cycle = " + cycle + "（缺失时按 monthly 处理）");
        rationale.add("推演为只读沙盘：不落库、不产生真实风险记录");

        BigDecimal monthlySaving = BigDecimal.ZERO;
        int risksRemoved = 0;
        BigDecimal afterMonthlyCost = price;
        int afterRiskCount = before.riskCount();

        switch (scenario) {
            case "cancel" -> {
                BigDecimal cumulative = BigDecimal.ZERO;
                for (int m = 1; m <= MONTHS; m++) {
                    cumulative = cumulative.add(price);
                    months.add(new SimulationMonth(m, monthLabel(m), BigDecimal.ZERO, cumulative));
                }
                for (WorldRisk risk : openRisks) {
                    resolvedRisks.add(new SimulationImpact(risk.getRiskType(), risk.getLevel(),
                            risk.getTitle(), risk.getRuleCode()));
                }
                rationale.add("退订口径：该实体名下 " + resolvedRisks.size() + " 条未决风险视为随之消除");
                if (!autoRenew) {
                    rationale.add("该订阅未开启自动续费（auto_renew=false），到期不续订即可生效");
                }
                monthlySaving = price.multiply(BigDecimal.valueOf(MONTHS));
                risksRemoved = resolvedRisks.size();
                afterMonthlyCost = BigDecimal.ZERO;
                afterRiskCount = before.riskCount() - resolvedRisks.size();
                timeline.add(new SimulationTimelineEvent(DATE_FMT.format(LocalDate.now()),
                        "执行退订，停止扣费，" + resolvedRisks.size() + " 条未决风险随之消除"));
                String recommendation = "建议退订：12 个月可节省 " + monthlySaving.toPlainString()
                        + (budgetLimit != null ? "，月度预算占用同步下降" : "");
                return new SimulationResponse(entity.getId(), entity.getName(), scenario, price, months,
                        resolvedRisks, introducedRisks, recommendation, rationale,
                        before, new CostSnapshot(afterMonthlyCost, afterRiskCount),
                        monthlySaving, risksRemoved, timeline);
            }
            case "delay_goal" -> {
                BigDecimal cumulative = BigDecimal.ZERO;
                for (int m = 1; m <= MONTHS; m++) {
                    BigDecimal spend = m <= DELAY_MONTHS ? BigDecimal.ZERO : price;
                    cumulative = cumulative.add(spend);
                    months.add(new SimulationMonth(m, monthLabel(m), spend, cumulative));
                }
                introducedRisks.add(new SimulationImpact("contract", "medium",
                        "延后推演：" + DELAY_MONTHS + " 个月服务空窗，期间无法使用该服务", "SIM_DELAY_COVERAGE_GAP"));
                rationale.add("延后口径：前 " + DELAY_MONTHS + " 个月不产生支出，第 " + (DELAY_MONTHS + 1)
                        + " 个月起按 " + cycle + " 周期恢复扣费");
                monthlySaving = price.multiply(BigDecimal.valueOf(DELAY_MONTHS));
                afterMonthlyCost = price;
                afterRiskCount = before.riskCount() + introducedRisks.size();
                timeline.add(new SimulationTimelineEvent(DATE_FMT.format(LocalDate.now()),
                        "暂停订阅/续订，进入 " + DELAY_MONTHS + " 个月服务空窗，节省 " + monthlySaving.toPlainString()));
                timeline.add(new SimulationTimelineEvent(
                        DATE_FMT.format(LocalDate.now().plusMonths(DELAY_MONTHS)),
                        "恢复订阅，按 " + cycle + " 周期扣费 " + price.toPlainString()));
                String recommendation = "延后 " + DELAY_MONTHS + " 个月可少支出 " + monthlySaving.toPlainString()
                        + "，但存在服务空窗，需确认空窗期内不依赖该服务";
                return new SimulationResponse(entity.getId(), entity.getName(), scenario, price, months,
                        resolvedRisks, introducedRisks, recommendation, rationale,
                        before, new CostSnapshot(afterMonthlyCost, afterRiskCount),
                        monthlySaving, risksRemoved, timeline);
            }
            case "increase_budget" -> {
                if (budgetLimit == null) {
                    throw new BizException(ResultCode.PARAM_INVALID,
                            "该实体缺少 budget_limit 事实，无法执行 increase_budget 推演");
                }
                BigDecimal cumulative = BigDecimal.ZERO;
                for (int m = 1; m <= MONTHS; m++) {
                    cumulative = cumulative.add(price);
                    months.add(new SimulationMonth(m, monthLabel(m), price, cumulative));
                }
                BigDecimal newLimit = budgetLimit.multiply(new BigDecimal("1.2")).setScale(2, RoundingMode.HALF_UP);
                List<WorldRisk> budgetRisks = openRisks.stream()
                        .filter(risk -> isBudgetRelated(risk))
                        .toList();
                for (WorldRisk risk : budgetRisks) {
                    resolvedRisks.add(new SimulationImpact(risk.getRiskType(), risk.getLevel(),
                            risk.getTitle(), risk.getRuleCode()));
                }
                rationale.add("上调口径：预算上限由 " + budgetLimit.toPlainString() + " 上调至 "
                        + newLimit.toPlainString() + "（上调 20%），月支出不变");
                risksRemoved = budgetRisks.size();
                afterRiskCount = before.riskCount() - risksRemoved;
                timeline.add(new SimulationTimelineEvent(DATE_FMT.format(LocalDate.now()),
                        "预算上限由 " + budgetLimit.toPlainString() + " 上调至 " + newLimit.toPlainString()
                                + "，消除 " + risksRemoved + " 条预算类风险"));
                String recommendation = risksRemoved > 0
                        ? "预算上调至 " + newLimit.toPlainString() + " 后可消除 " + risksRemoved
                                + " 条预算类风险，月支出不变（不产生节省）"
                        : "当前支出未超出预算，上调预算暂无收益，建议维持现状";
                return new SimulationResponse(entity.getId(), entity.getName(), scenario, price, months,
                        resolvedRisks, introducedRisks, recommendation, rationale,
                        before, new CostSnapshot(afterMonthlyCost, afterRiskCount),
                        monthlySaving, risksRemoved, timeline);
            }
            default -> {
                // keep 场景
                BigDecimal cumulative = BigDecimal.ZERO;
                for (int m = 1; m <= MONTHS; m++) {
                    cumulative = cumulative.add(price);
                    months.add(new SimulationMonth(m, monthLabel(m), price, cumulative));
                }
                WorldFact renewalFact = facts.get("subscription_renewal_at");
                if (autoRenew && renewalFact != null) {
                    Instant renewalAt = parseInstant(renewalFact.getNormalizedValue());
                    long daysToRenewal = renewalAt == null ? -1
                            : java.time.Duration.between(Instant.now(), renewalAt).toDays();
                    if (daysToRenewal >= 0 && daysToRenewal <= 30) {
                        introducedRisks.add(new SimulationImpact("contract", daysToRenewal <= 7 ? "high" : "medium",
                                "保留推演：续费日临近（" + daysToRenewal + " 天后）", "SIM_KEEP_RENEWAL_30D"));
                        timeline.add(new SimulationTimelineEvent(
                                DATE_FMT.format(LocalDate.ofInstant(renewalAt, ZoneId.systemDefault())),
                                "自动续费扣费 " + price.toPlainString()));
                    }
                }
                if (budgetLimit != null && price.compareTo(budgetLimit) > 0) {
                    introducedRisks.add(new SimulationImpact("budget", "high",
                            "保留推演：月费用超出预算上限 " + budgetLimit.toPlainString(), "SIM_KEEP_BUDGET_OVER"));
                }
                rationale.add("保留口径：按 " + cycle + " 周期持续扣费；假设性风险阈值与规则引擎同源（30 天分级）");
                afterRiskCount = before.riskCount() + introducedRisks.size();
                if (timeline.isEmpty()) {
                    timeline.add(new SimulationTimelineEvent(DATE_FMT.format(LocalDate.now()),
                            "继续按 " + cycle + " 周期扣费 " + price.toPlainString()));
                }
                String recommendation = introducedRisks.isEmpty()
                        ? "可保留：12 个月支出 " + cumulative.toPlainString() + "，未触发预算或续费预警"
                        : "谨慎保留：存在 " + introducedRisks.size() + " 条假设性风险，建议退订或调整预算";
                return new SimulationResponse(entity.getId(), entity.getName(), scenario, price, months,
                        resolvedRisks, introducedRisks, recommendation, rationale,
                        before, new CostSnapshot(afterMonthlyCost, afterRiskCount),
                        monthlySaving, risksRemoved, timeline);
            }
        }
    }

    /** 预算类风险：规则引擎与 AI 侧规则均以 budget 为风险类型或 BUDGET 为规则代码前缀 */
    private static boolean isBudgetRelated(WorldRisk risk) {
        return "budget".equals(risk.getRiskType())
                || (risk.getRuleCode() != null && risk.getRuleCode().toUpperCase().contains("BUDGET"));
    }

    private Map<String, WorldFact> loadActiveFactsBySubject(Long userId, Long subjectId) {
        List<WorldFact> list = factMapper.selectList(new LambdaQueryWrapper<WorldFact>()
                .eq(WorldFact::getUserId, userId)
                .eq(WorldFact::getSubjectId, subjectId)
                .eq(WorldFact::getStatus, "active"));
        Map<String, WorldFact> byPredicate = new HashMap<>();
        for (WorldFact fact : list) {
            byPredicate.putIfAbsent(fact.getPredicate(), fact);
        }
        return byPredicate;
    }

    private static String factValue(Map<String, WorldFact> facts, String predicate, String fallback) {
        WorldFact fact = facts.get(predicate);
        if (fact == null || fact.getNormalizedValue() == null || fact.getNormalizedValue().isBlank()) {
            return fallback;
        }
        return fact.getNormalizedValue();
    }

    private static BigDecimal parseOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Instant parseInstant(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value).atStartOfDay(ZoneId.systemDefault()).toInstant();
        } catch (RuntimeException e) {
            try {
                return Instant.parse(value);
            } catch (RuntimeException e2) {
                return null;
            }
        }
    }

    private static String monthLabel(int month) {
        return MONTH_LABEL_FMT.format(LocalDate.now().plusMonths(month));
    }
}
