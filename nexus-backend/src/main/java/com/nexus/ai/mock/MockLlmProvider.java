package com.nexus.ai.mock;

import java.util.List;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.nexus.ai.LlmProvider;
import com.nexus.ai.ask.AskAnswerGenerator;
import com.nexus.ai.ask.AskTemplateRenderer;
import com.nexus.ai.ask.EvidenceReranker;
import com.nexus.ai.briefing.BriefingNarrationHighlight;
import com.nexus.ai.briefing.BriefingNarrator;
import com.nexus.ai.dto.LlmRequest;
import com.nexus.ai.dto.ScoredEvidence;

/**
 * 本地 mock 大模型实现。仅用于无云凭证时验证「模板渲染 → JSON → Schema 校验」链路；
 * 抽取输出由 RuleBasedExtractor 基于原文确定性生成，问答/重排输出基于同一份证据确定性生成，不含写死的业务数据。
 * 真实演示与验收必须设置 nexus.ai.mode=real。
 */
@Component
@ConditionalOnProperty(prefix = "nexus.ai", name = "mode", havingValue = "mock")
public class MockLlmProvider implements LlmProvider {

    private static final String EXTRACTION_TEMPLATE = "extraction";
    private static final String RISK_EXPLAIN_TEMPLATE = "risk-explain";

    private final RuleBasedExtractor ruleBasedExtractor;

    public MockLlmProvider(RuleBasedExtractor ruleBasedExtractor) {
        this.ruleBasedExtractor = ruleBasedExtractor;
    }

    @Override
    public String providerName() {
        return "mock-rule-based";
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public LlmRequest.LlmResponse complete(LlmRequest request) {
        // Ask NEXUS（最终版冲刺 B-1/B-2）：按同一份证据生成确定性输出，验证「模板渲染 → 引用解析 → citations」链路。
        // 回答内容全部来自证据，不含写死的业务数据。
        if (AskAnswerGenerator.ASK_ANSWER_TEMPLATE.equals(request.templateId())) {
            return new LlmRequest.LlmResponse(
                    AskTemplateRenderer.renderMockAnswer(evidenceOf(request)), "mock-rule-based", Map.of());
        }
        if (EvidenceReranker.ASK_RERANK_TEMPLATE.equals(request.templateId())) {
            // mock 模式按调用方传入的词面顺序回显编号，等价于「重排 = 不改动顺序」
            String order = evidenceOf(request).stream().map(e -> "\"" + e.item().label() + "\"")
                    .collect(java.util.stream.Collectors.joining(","));
            return new LlmRequest.LlmResponse("{\"order\":[" + order + "]}", "mock-rule-based", Map.of());
        }
        if (BriefingNarrator.BRIEFING_NARRATE_TEMPLATE.equals(request.templateId())) {
            // 简报语言组织：mock 模式只复述规则已给出的高亮与编号，不生成新事实
            return new LlmRequest.LlmResponse(mockBriefingSummary(request),
                    "mock-rule-based", Map.of());
        }
        if (EXTRACTION_TEMPLATE.equals(request.templateId())) {
            Object sourceText = request.variables() == null ? null : request.variables().get("sourceText");
            Object sourceId = request.variables() == null ? null : request.variables().get("sourceId");
            String content = ruleBasedExtractor.extract(
                    sourceText == null ? "" : String.valueOf(sourceText),
                    sourceId == null ? null : String.valueOf(sourceId));
            return new LlmRequest.LlmResponse(content, "mock-rule-based", Map.of());
        }
        if (RISK_EXPLAIN_TEMPLATE.equals(request.templateId())) {
            String content = "该风险由固定规则命中产生，说明中的日期与金额均来自已入库事实，"
                    + "请按规则提示的时间窗口处理，避免错过关键节点。";
            Object advice = request.variables() == null ? null : request.variables().get("adviceTemplate");
            if (advice != null && !String.valueOf(advice).isBlank()) {
                content += " " + String.valueOf(advice).strip();
            }
            return new LlmRequest.LlmResponse(content, "mock-rule-based", Map.of());
        }
        return new LlmRequest.LlmResponse("{}", "mock-rule-based", Map.of());
    }

    /** 调用方随请求携带的 evidenceItems（List<ScoredEvidence>），模板渲染会忽略该键 */
    @SuppressWarnings("unchecked")
    private static List<ScoredEvidence> evidenceOf(LlmRequest request) {
        Object raw = request.variables() == null ? null : request.variables().get("evidenceItems");
        return raw instanceof List<?> list ? (List<ScoredEvidence>) list : List.of();
    }

    /** 调用方随请求携带的 narrationHighlights（List<BriefingNarrationHighlight>） */
    @SuppressWarnings("unchecked")
    private static List<BriefingNarrationHighlight> narrationHighlightsOf(LlmRequest request) {
        Object raw = request.variables() == null ? null : request.variables().get("narrationHighlights");
        return raw instanceof List<?> list ? (List<BriefingNarrationHighlight>) list : List.of();
    }

    /** mock 摘要：只取前两条高亮，编号来自输入，长度受 narrator 校验约束 */
    private static String mockBriefingSummary(LlmRequest request) {
        Object type = request.variables() == null ? null : request.variables().get("type");
        String label = "weekly".equals(type) ? "本周" : "今天";
        List<BriefingNarrationHighlight> items = narrationHighlightsOf(request);
        if (items.isEmpty()) {
            return label + "无待处理事项，一切正常。";
        }
        StringBuilder sb = new StringBuilder(label).append("需要关注 ").append(items.size()).append(" 项：");
        for (int i = 0; i < Math.min(2, items.size()); i++) {
            BriefingNarrationHighlight item = items.get(i);
            if (i > 0) {
                sb.append("；");
            }
            sb.append(item.title() == null ? "" : item.title())
                    .append(" [").append(item.ruleCode() == null ? "" : item.ruleCode()).append("]");
        }
        return sb.append("。请优先处理高风险项。").toString();
    }
}