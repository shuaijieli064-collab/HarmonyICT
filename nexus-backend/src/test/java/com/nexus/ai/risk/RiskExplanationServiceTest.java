package com.nexus.ai.risk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.nexus.ai.LlmProvider;
import com.nexus.ai.config.AiProperties;
import com.nexus.ai.dto.LlmRequest;
import com.nexus.risk.entity.RiskRuleConfig;
import com.nexus.risk.mapper.RiskRuleConfigMapper;

/**
 * 规则解释模板消费验证：advice_template 必须被读取并进 Prompt；
 * MaaS 不可用时回退渲染后的模板；输出不得含金融操作指令；规则码按最长前缀匹配规则族。
 */
class RiskExplanationServiceTest {

    private LlmProvider llmProvider;
    private RiskRuleConfigMapper mapper;
    private RiskExplanationService service;
    private RiskExplanationInput input;

    @BeforeEach
    void setUp() {
        llmProvider = mock(LlmProvider.class);
        mapper = mock(RiskRuleConfigMapper.class);
        when(llmProvider.isAvailable()).thenReturn(true);
        service = new RiskExplanationService(llmProvider, new AiProperties(), mapper);
        input = new RiskExplanationInput("SUBSCRIPTION_EXPIRY_7D", "expiry", "high",
                "Netflix 订阅将在 7 天内到期", "订阅续费日进入 7 天窗口",
                List.of("subscription_renewal_at=2026-12-10"));
    }

    private RiskRuleConfig config(String key, String adviceTemplate) {
        RiskRuleConfig config = new RiskRuleConfig();
        config.setRuleKey(key);
        config.setAdviceTemplate(adviceTemplate);
        config.setDescription(key + " 规则描述");
        return config;
    }

    private void respondWith(String content) {
        when(llmProvider.complete(any(LlmRequest.class)))
                .thenReturn(new LlmRequest.LlmResponse(content, "mock-model", Map.of()));
    }

    @Test
    void consumesAdviceTemplateInPromptAndReturnsValidExplanation() {
        when(mapper.selectList(any())).thenReturn(List.of(
                config("SUBSCRIPTION_EXPIRY", "请在「{{title}}」前完成续期核对")));
        String explanation = "该风险由规则命中：Netflix 订阅将在 7 天内到期，请提前核对避免服务中断。";
        respondWith(explanation);

        assertEquals(explanation, service.explain(input));

        ArgumentCaptor<LlmRequest> captor = ArgumentCaptor.forClass(LlmRequest.class);
        verify(llmProvider).complete(captor.capture());
        LlmRequest request = captor.getValue();
        assertEquals(RiskExplanationService.RISK_EXPLAIN_TEMPLATE, request.templateId());
        assertEquals(new AiProperties().getMaas().getTemperature(), request.temperature());
        assertTrue(String.valueOf(request.variables().get("adviceTemplate")).contains("完成续期核对"));
        assertTrue(String.valueOf(request.variables().get("facts")).contains("2026-12-10"));
    }

    @Test
    void fallsBackToRenderedAdviceWhenModelThrows() {
        when(mapper.selectList(any())).thenReturn(List.of(
                config("SUBSCRIPTION_EXPIRY", "请在「{{title}}」前完成续期核对")));
        when(llmProvider.complete(any(LlmRequest.class)))
                .thenThrow(new IllegalStateException("timeout"));

        String result = service.explain(input);

        assertTrue(result.contains("Netflix 订阅将在 7 天内到期"), result);
        assertTrue(result.contains("完成续期核对"), result);
    }

    @Test
    void forbiddenFinancialPhraseFallsBackToTemplate() {
        when(mapper.selectList(any())).thenReturn(List.of(
                config("SUBSCRIPTION_EXPIRY", "请核对订阅状态")));
        respondWith("建议购买替代服务以规避风险");

        assertTrue(service.explain(input).contains("请核对订阅状态"));
    }

    @Test
    void noAdviceAndUnavailableModelReturnsNull() {
        when(mapper.selectList(any())).thenReturn(List.of());
        when(llmProvider.isAvailable()).thenReturn(false);

        assertNull(service.explain(input));
    }

    @Test
    void ruleFamilyUsesLongestPrefix() {
        assertEquals("SUBSCRIPTION_EXPIRY", RiskExplanationService.resolveFamily("SUBSCRIPTION_EXPIRY_7D"));
        assertEquals("SCHEDULE_CONFLICT", RiskExplanationService.resolveFamily("SCHEDULE_CONFLICT_HOUR"));
        assertEquals("BUDGET_OVERSPENT", RiskExplanationService.resolveFamily("BUDGET_OVERSPENT"));
        assertEquals("DEADLINE", RiskExplanationService.resolveFamily("DEADLINE_1D"));
    }

    @Test
    void mapperExceptionDoesNotBreakExplanation() {
        when(mapper.selectList(any())).thenThrow(new IllegalStateException("db down"));
        respondWith("该风险由规则命中，请按规则提示处理。");

        assertTrue(service.explain(input).contains("该风险由规则命中"));
    }
}
