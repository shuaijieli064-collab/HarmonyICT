package com.nexus.ai.risk;

import java.time.Duration;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.nexus.ai.LlmProvider;
import com.nexus.ai.config.AiProperties;
import com.nexus.ai.dto.LlmRequest;
import com.nexus.common.cache.TtlCache;
import com.nexus.risk.entity.RiskRuleConfig;
import com.nexus.risk.mapper.RiskRuleConfigMapper;

/**
 * 规则解释模板消费（阶段三 B 侧增强）。
 *
 * <p>消费 risk_rule_config.advice_template：按规则族取配置里的处置建议模板，
 * 用 risk-explain 模板让 MaaS 做口语化解释。红线：结论仍由规则给出，
 * 模型只能改写措辞；模板缺失、MaaS 不可用或输出违规时回退渲染后的模板文本，
 * 再不行返回 null 由调用方保留原规则描述。
 */
@Component
public class RiskExplanationService {

    private static final Logger log = LoggerFactory.getLogger(RiskExplanationService.class);

    public static final String RISK_EXPLAIN_TEMPLATE = "risk-explain";
    private static final List<String> FAMILIES = List.of(
            "SUBSCRIPTION_PRICE_CONFLICT", "DUPLICATE_SUBSCRIPTION", "SCHEDULE_CONFLICT",
            "SUBSCRIPTION_EXPIRY", "WARRANTY_EXPIRY", "CERT_EXPIRY", "DATA_STALENESS",
            "BUDGET_OVERSPENT", "BUDGET_WARNING", "DEADLINE");
    private static final List<String> FORBIDDEN_PHRASES =
            List.of("建议买入", "建议卖出", "建议购买", "推荐购买", "买入", "卖出", "投资收益", "稳赚");
    private static final int MAX_EXPLANATION_LENGTH = 200;

    private final LlmProvider llmProvider;
    private final AiProperties properties;
    private final RiskRuleConfigMapper configMapper;
    private final TtlCache<Map<String, String>> adviceCache = new TtlCache<>(Duration.ofMinutes(5));

    public RiskExplanationService(LlmProvider llmProvider, AiProperties properties,
                                  RiskRuleConfigMapper configMapper) {
        this.llmProvider = llmProvider;
        this.properties = properties;
        this.configMapper = configMapper;
    }

    /**
     * @return MaaS 口语化解释；不可用时返回渲染后的 advice_template；都没有返回 null
     */
    public String explain(RiskExplanationInput input) {
        if (input == null || isBlank(input.ruleCode())) {
            return null;
        }
        String family = resolveFamily(input.ruleCode());
        String advice = renderAdvice(loadAdvice().get(family), input);

        if (llmProvider == null || !llmProvider.isAvailable()) {
            log.warn("MaaS 不可用，风险解释回退配置模板 family={}", family);
            return advice;
        }

        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("riskType", valueOrEmpty(input.riskType()));
        variables.put("level", valueOrEmpty(input.level()));
        variables.put("ruleCode", input.ruleCode());
        variables.put("title", valueOrEmpty(input.title()));
        variables.put("description", valueOrEmpty(input.description()));
        variables.put("adviceTemplate", valueOrEmpty(advice));
        variables.put("facts", input.facts() == null ? "" : String.join("、", input.facts()));

        String content;
        try {
            LlmRequest.LlmResponse response = llmProvider.complete(new LlmRequest(
                    RISK_EXPLAIN_TEMPLATE, variables, properties.getMaas().getTemperature()));
            content = response == null ? null : response.content();
        } catch (Exception e) {
            // 只记异常类型，不记录风险内容与用户事实
            log.warn("MaaS 风险解释失败，回退配置模板 family={} reason={}",
                    family, e.getClass().getSimpleName());
            return advice;
        }
        String validated = validate(content);
        return validated == null ? advice : validated;
    }

    /** 规则码带档位后缀，取最长匹配的规则族键 */
    static String resolveFamily(String ruleCode) {
        String code = ruleCode.toUpperCase(Locale.ROOT);
        return FAMILIES.stream()
                .filter(code::startsWith)
                .max(Comparator.comparingInt(String::length))
                .orElse(code);
    }

    /** 配置缓存 5 分钟；读库异常按空表处理，不影响主流程 */
    private Map<String, String> loadAdvice() {
        Map<String, String> cached = adviceCache.get("all");
        if (cached != null) {
            return cached;
        }
        Map<String, String> loaded = new HashMap<>();
        if (configMapper != null) {
            try {
                for (RiskRuleConfig config : configMapper.selectList(null)) {
                    if (config == null || isBlank(config.getRuleKey())) {
                        continue;
                    }
                    String advice = firstNonBlank(config.getAdviceTemplate(), config.getDescription());
                    if (advice != null) {
                        loaded.put(config.getRuleKey(), advice);
                    }
                }
            } catch (RuntimeException e) {
                log.warn("读取规则处置建议模板失败，按空模板回退: {}", e.getClass().getSimpleName());
            }
        }
        Map<String, String> snapshot = Map.copyOf(loaded);
        adviceCache.put("all", snapshot);
        return snapshot;
    }

    /** 模板变量只替换规则已给出的字段，避免模板引入额外事实 */
    static String renderAdvice(String template, RiskExplanationInput input) {
        if (isBlank(template)) {
            return null;
        }
        String rendered = template;
        rendered = rendered.replace("{{ruleCode}}", valueOrEmpty(input.ruleCode()));
        rendered = rendered.replace("{{title}}", valueOrEmpty(input.title()));
        rendered = rendered.replace("{{description}}", valueOrEmpty(input.description()));
        rendered = rendered.replace("{{facts}}",
                input.facts() == null ? "" : String.join("、", input.facts()));
        rendered = rendered.replace("{{level}}", valueOrEmpty(input.level()));
        return rendered.strip();
    }

    private static String validate(String content) {
        if (isBlank(content)) {
            return null;
        }
        String text = content.strip();
        if (text.length() > MAX_EXPLANATION_LENGTH) {
            log.warn("MaaS 风险解释超长，回退配置模板 length={}", text.length());
            return null;
        }
        for (String phrase : FORBIDDEN_PHRASES) {
            if (text.contains(phrase)) {
                log.warn("MaaS 风险解释命中禁用措辞，回退配置模板");
                return null;
            }
        }
        return text;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String valueOrEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String firstNonBlank(String primary, String fallback) {
        return !isBlank(primary) ? primary.strip() : (!isBlank(fallback) ? fallback.strip() : null);
    }
}
