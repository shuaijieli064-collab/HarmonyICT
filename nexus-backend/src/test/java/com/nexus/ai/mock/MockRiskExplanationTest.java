package com.nexus.ai.mock;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.ai.config.AiProperties;
import com.nexus.ai.risk.RiskExplanationInput;
import com.nexus.ai.risk.RiskExplanationService;
import com.nexus.risk.entity.RiskRuleConfig;
import com.nexus.risk.mapper.RiskRuleConfigMapper;

/**
 * mock 模式验证：advice_template 经 MockLlmProvider 后仍能通过解释校验，
 * 本地无云凭证也能跑通「配置模板 → 风险解释」链路。
 */
class MockRiskExplanationTest {

    @Test
    void mockExplanationContainsAdviceTemplate() {
        RiskRuleConfigMapper mapper = mock(RiskRuleConfigMapper.class);
        RiskRuleConfig config = new RiskRuleConfig();
        config.setRuleKey("SUBSCRIPTION_EXPIRY");
        config.setAdviceTemplate("请提前核对订阅状态");
        when(mapper.selectList(any())).thenReturn(List.of(config));

        MockLlmProvider mockProvider = new MockLlmProvider(new RuleBasedExtractor(new ObjectMapper()));
        RiskExplanationService service = new RiskExplanationService(mockProvider, new AiProperties(), mapper);
        RiskExplanationInput input = new RiskExplanationInput("SUBSCRIPTION_EXPIRY_7D", "expiry", "high",
                "Netflix 订阅将在 7 天内到期", "订阅续费日进入 7 天窗口", List.of());

        String result = service.explain(input);

        assertTrue(result.contains("该风险由固定规则命中"), result);
        assertTrue(result.contains("请提前核对订阅状态"), result);
    }
}
