package com.nexus.ai.risk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.nexus.ai.risk.RuleAdviceCatalog.RuleAdvice;

class RuleAdviceCatalogTest {

    private static final Set<String> EXPECTED_KEYS = Set.of(
            "CERT_EXPIRY", "DATA_STALENESS", "WARRANTY_EXPIRY", "SUBSCRIPTION_EXPIRY",
            "DEADLINE", "BUDGET_WARNING", "BUDGET_OVERSPENT", "DUPLICATE_SUBSCRIPTION",
            "SCHEDULE_CONFLICT", "SUBSCRIPTION_PRICE_CONFLICT");

    private static final Set<String> ALLOWED_VARIABLES =
            Set.of("ruleCode", "title", "description", "facts", "level");

    private static final List<String> FORBIDDEN_PHRASES =
            List.of("建议买入", "建议卖出", "建议购买", "推荐购买", "买入", "卖出", "投资收益", "稳赚");

    private static final Pattern VARIABLE = Pattern.compile("\\{\\{([a-zA-Z]+)\\}\\}");

    @Test
    void allTenFamiliesHaveBothTexts() {
        List<RuleAdvice> all = RuleAdviceCatalog.ALL;
        assertEquals(10, all.size());
        assertEquals(EXPECTED_KEYS, all.stream().map(RuleAdvice::ruleKey).collect(Collectors.toSet()));
        for (RuleAdvice advice : all) {
            assertTrue(!advice.explanationTemplate().isBlank(), advice.ruleKey() + " 解释模板为空");
            assertTrue(!advice.adviceTemplate().isBlank(), advice.ruleKey() + " 处置建议为空");
            assertTrue(advice.adviceTemplate().length() <= 200,
                    advice.ruleKey() + " 处置建议超过 200 字");
        }
    }

    @Test
    void lookupIsCaseInsensitiveAndUnknownKeyReturnsNull() {
        assertNotNull(RuleAdviceCatalog.byRuleKey("deadline"));
        assertEquals(RuleAdviceCatalog.byRuleKey("DEADLINE"), RuleAdviceCatalog.byRuleKey("deadline"));
        // 目录按规则族键索引；档位后缀由 RiskExplanationService.resolveFamily 处理
        assertNull(RuleAdviceCatalog.byRuleKey("DEADLINE_7D"));
        assertNull(RuleAdviceCatalog.byRuleKey("NOT_A_RULE"));
        assertNull(RuleAdviceCatalog.byRuleKey(null));
    }

    @Test
    void textsDoNotContainForbiddenFinancialPhrases() {
        for (RuleAdvice advice : RuleAdviceCatalog.ALL) {
            for (String phrase : FORBIDDEN_PHRASES) {
                assertTrue(!advice.explanationTemplate().contains(phrase),
                        advice.ruleKey() + " 解释模板含禁用措辞: " + phrase);
                assertTrue(!advice.adviceTemplate().contains(phrase),
                        advice.ruleKey() + " 处置建议含禁用措辞: " + phrase);
            }
        }
    }

    @Test
    void templatesUseOnlySupportedVariables() {
        for (RuleAdvice advice : RuleAdviceCatalog.ALL) {
            for (String template : List.of(advice.explanationTemplate(), advice.adviceTemplate())) {
                Matcher matcher = VARIABLE.matcher(template);
                while (matcher.find()) {
                    assertTrue(ALLOWED_VARIABLES.contains(matcher.group(1)),
                            advice.ruleKey() + " 含不支持的模板变量: " + matcher.group(1));
                }
            }
            // 解释模板必须带 ruleCode，保证结论可追溯到规则
            assertTrue(advice.explanationTemplate().contains("{{ruleCode}}"),
                    advice.ruleKey() + " 解释模板缺少 ruleCode");
        }
    }

    @Test
    void sqlUpdatesAreCopyPasteSafe() {
        String sql = RuleAdviceCatalog.toSqlUpdates();
        assertEquals(10, sql.lines().count());
        assertTrue(!sql.contains("= ''"), "SQL 片段存在空模板");
        for (RuleAdvice advice : RuleAdviceCatalog.ALL) {
            assertTrue(sql.contains("WHERE rule_key = '" + advice.ruleKey() + "'"),
                    advice.ruleKey() + " 缺少 UPDATE 语句");
            // 文案不含单引号，拼接后不会破坏 SQL
            assertTrue(!advice.adviceTemplate().contains("'"),
                    advice.ruleKey() + " 文案含单引号，需转义后再落 SQL");
        }
    }

    @Test
    void explanationReusesRuleDescriptionWithoutNewFacts() {
        for (RuleAdvice advice : RuleAdviceCatalog.ALL) {
            assertTrue(advice.explanationTemplate().contains("{{description}}"),
                    advice.ruleKey() + " 解释模板未复用规则 description");
        }
    }
}
