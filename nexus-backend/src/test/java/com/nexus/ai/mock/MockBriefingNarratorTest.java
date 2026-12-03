package com.nexus.ai.mock;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.ai.briefing.BriefingNarrationHighlight;
import com.nexus.ai.briefing.MaasBriefingNarrator;
import com.nexus.ai.config.AiProperties;

/**
 * mock 模式链路验证：MockLlmProvider 生成的摘要必须能过 narrator 校验，
 * 这样本地无云凭证时简报语言组织链路也能完整跑通。
 */
class MockBriefingNarratorTest {

    @Test
    void mockSummaryKeepsRuleCodeAndIsAccepted() {
        MockLlmProvider mockProvider = new MockLlmProvider(new RuleBasedExtractor(new ObjectMapper()));
        MaasBriefingNarrator narrator = new MaasBriefingNarrator(mockProvider, new AiProperties());
        List<BriefingNarrationHighlight> highlights = List.of(
                new BriefingNarrationHighlight("SUBSCRIPTION_EXPIRY_7D", "high",
                        "Netflix 订阅将在 7 天内到期", "建议提前续期"),
                new BriefingNarrationHighlight("BUDGET_OVERSPENT", "medium",
                        "订阅支出占月度预算 116%", "核对预算上限"));

        String summary = narrator.narrate("daily", highlights, "fallback");

        assertNotNull(summary, "mock 摘要应通过校验，不应回退");
        assertTrue(summary.contains("Netflix"), summary);
        assertTrue(summary.contains("[SUBSCRIPTION_EXPIRY_7D]"), summary);
        assertTrue(summary.contains("[BUDGET_OVERSPENT]"), summary);
    }
}
