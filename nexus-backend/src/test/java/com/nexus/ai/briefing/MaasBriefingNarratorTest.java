package com.nexus.ai.briefing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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

/**
 * 简报语言组织验证：只做文字组织，不改规则结论。
 * 模型不可用、超时、空输出、超长、编号幻觉、金融指令一律回退 null（由调用方走确定性摘要）。
 */
class MaasBriefingNarratorTest {

    private LlmProvider llmProvider;
    private MaasBriefingNarrator narrator;
    private List<BriefingNarrationHighlight> highlights;

    @BeforeEach
    void setUp() {
        llmProvider = mock(LlmProvider.class);
        when(llmProvider.isAvailable()).thenReturn(true);
        narrator = new MaasBriefingNarrator(llmProvider, new AiProperties());
        highlights = List.of(
                new BriefingNarrationHighlight("SUBSCRIPTION_EXPIRY_7D", "high",
                        "Netflix 订阅将在 7 天内到期", "建议提前续期"),
                new BriefingNarrationHighlight("BUDGET_OVERSPENT", "medium",
                        "订阅支出占月度预算 116%", "核对预算上限"));
    }

    private void respondWith(String content) {
        when(llmProvider.complete(any(LlmRequest.class)))
                .thenReturn(new LlmRequest.LlmResponse(content, "mock-model", Map.of()));
    }

    @Test
    void validSummaryIsReturnedWithTemplateAndConfiguredTemperature() {
        String summary = "今天有 2 项需要关注：Netflix 订阅将在 7 天内到期 [SUBSCRIPTION_EXPIRY_7D]；"
                + "订阅支出占月度预算 116% [BUDGET_OVERSPENT]。请优先处理高风险项。";
        respondWith(summary);

        assertEquals(summary, narrator.narrate("daily", highlights, "fallback"));

        ArgumentCaptor<LlmRequest> captor = ArgumentCaptor.forClass(LlmRequest.class);
        verify(llmProvider).complete(captor.capture());
        LlmRequest request = captor.getValue();
        assertEquals(BriefingNarrator.BRIEFING_NARRATE_TEMPLATE, request.templateId());
        assertEquals(new AiProperties().getMaas().getTemperature(), request.temperature());
        assertTrue(String.valueOf(request.variables().get("highlights")).contains("SUBSCRIPTION_EXPIRY_7D"));
        assertTrue(String.valueOf(request.variables().get("ruleCodes")).contains("BUDGET_OVERSPENT"));
        assertTrue(request.variables().containsKey("narrationHighlights"));
    }

    @Test
    void hallucinatedRuleCodeFallsBackToNull() {
        respondWith("今天有订阅到期风险 [FAKE_RULE_999]。");

        assertNull(narrator.narrate("daily", highlights, "fallback"));
    }

    @Test
    void summaryWithoutRuleCodeFallsBackToNull() {
        respondWith("今天有 2 项需要关注，请优先处理高风险项。");

        assertNull(narrator.narrate("daily", highlights, "fallback"));
    }

    @Test
    void blankOrTooLongSummaryFallsBackToNull() {
        respondWith("   ");
        assertNull(narrator.narrate("daily", highlights, "fallback"));

        respondWith("[SUBSCRIPTION_EXPIRY_7D]".repeat(30));
        assertNull(narrator.narrate("daily", highlights, "fallback"));
    }

    @Test
    void forbiddenFinancialPhraseFallsBackToNull() {
        respondWith("建议买入相关服务以规避风险 [SUBSCRIPTION_EXPIRY_7D]。");

        assertNull(narrator.narrate("daily", highlights, "fallback"));
    }

    @Test
    void unavailableProviderSkipsModelCall() {
        when(llmProvider.isAvailable()).thenReturn(false);

        assertNull(narrator.narrate("daily", highlights, "fallback"));
        verify(llmProvider, never()).complete(any(LlmRequest.class));
    }

    @Test
    void modelExceptionFallsBackToNull() {
        when(llmProvider.complete(any(LlmRequest.class)))
                .thenThrow(new IllegalStateException("timeout"));

        assertNull(narrator.narrate("daily", highlights, "fallback"));
    }

    @Test
    void emptyHighlightsSkipModelCall() {
        assertNull(narrator.narrate("daily", List.of(), "fallback"));
        verify(llmProvider, never()).complete(any(LlmRequest.class));
    }
}
