package com.nexus.ai.risk;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.nexus.ai.RiskAnalysisProvider;
import com.nexus.ai.dto.RiskAnalysisRequest;
import com.nexus.risk.config.RiskRuleConfigService;

/**
 * 风险规则引擎入口：按注册顺序执行全部规则，结果按 ruleCode + 实体 + 标题去重，
 * 再按等级（high → low）排序。只做纯计算，不访问数据库，入库由 A 的服务负责。
 * P1-2 规则资产化：规则族开关与阈值窗口来自 risk_rule_config（经 RiskRuleConfigService），
 * 通过评估上下文传给规则层；configService 为 null 时全部规则按代码默认值运行（测试直通）。
 */
@Component
public class DefaultRiskAnalysisProvider implements RiskAnalysisProvider {

    private static final Logger log = LoggerFactory.getLogger(DefaultRiskAnalysisProvider.class);

    private final List<RiskRule> rules;
    private final RiskRuleConfigService configService;

    public DefaultRiskAnalysisProvider(List<RiskRule> rules) {
        this(rules, null);
    }

    @Autowired
    public DefaultRiskAnalysisProvider(List<RiskRule> rules, RiskRuleConfigService configService) {
        this.rules = rules == null ? List.of() : rules;
        this.configService = configService;
    }

    @Override
    public String providerName() {
        return "rule-engine-v1";
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public RiskAnalysisRequest.RiskAnalysisResult analyze(RiskAnalysisRequest request) {
        if (request == null) {
            return new RiskAnalysisRequest.RiskAnalysisResult(List.of());
        }
        Map<String, Integer> thresholds = new HashMap<>();
        Set<String> disabled = new HashSet<>();
        if (configService != null) {
            for (RiskRuleConfigService.RuleConfig config : configService.loadAll().values()) {
                if (config.thresholdDays() != null) {
                    thresholds.put(config.ruleKey(), config.thresholdDays());
                }
                if (!config.enabled()) {
                    disabled.add(config.ruleKey());
                }
            }
        }
        RiskEvaluationContext context = new RiskEvaluationContext(
                request.facts(), request.events(), request.analysisAt(), thresholds, disabled);

        Map<String, RiskAnalysisRequest.DetectedRisk> unique = new LinkedHashMap<>();
        for (RiskRule rule : rules) {
            for (RiskAnalysisRequest.DetectedRisk risk : rule.evaluate(context)) {
                unique.putIfAbsent(key(risk), risk);
            }
        }

        List<RiskAnalysisRequest.DetectedRisk> sorted = unique.values().stream()
                .sorted(Comparator.comparingInt(
                        (RiskAnalysisRequest.DetectedRisk risk) -> levelWeight(risk.level()))
                        .reversed()
                        .thenComparing(RiskAnalysisRequest.DetectedRisk::title))
                .toList();

        log.debug("风险分析完成 facts={} events={} risks={}",
                context.facts().size(), context.events().size(), sorted.size());
        return new RiskAnalysisRequest.RiskAnalysisResult(sorted);
    }

    private String key(RiskAnalysisRequest.DetectedRisk risk) {
        return risk.ruleCode() + "|" + risk.entityId() + "|" + risk.title();
    }

    private int levelWeight(String level) {
        if ("high".equals(level)) {
            return 3;
        }
        if ("medium".equals(level)) {
            return 2;
        }
        return 1;
    }
}