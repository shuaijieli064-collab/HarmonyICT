package com.nexus.ai.ask;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.nexus.ai.LlmProvider;
import com.nexus.ai.config.AiProperties;
import com.nexus.ai.dto.LlmRequest;
import com.nexus.ai.dto.ScoredEvidence;

/**
 * 问答回答生成（最终版冲刺 B-1）：用 ask-answer 模板把问题与证据交给 LlmProvider。
 * 只负责「调用模型」这一步；模型输出的引用解析由 {@link AnswerCitationResolver} 完成，
 * 模型不可用时的模板回答由 {@link AskTemplateRenderer} 提供（A-5 降级）。
 * 变量表额外携带 evidenceItems，供 mock 模式按同一份证据生成确定性回答。
 */
@Component
public class AskAnswerGenerator {

    public static final String ASK_ANSWER_TEMPLATE = "ask-answer";

    private final LlmProvider llmProvider;
    private final AiProperties properties;

    public AskAnswerGenerator(LlmProvider llmProvider, AiProperties properties) {
        this.llmProvider = llmProvider;
        this.properties = properties;
    }

    /**
     * @return 模型输出原文（含 [sourceId|factId] 形式的证据编号）
     * @throws RuntimeException MaaS 未配置/超时/响应异常时原样抛出，由调用方降级
     */
    public String generate(String question, List<ScoredEvidence> evidence) {
        Map<String, Object> variables = Map.of(
                "question", question,
                "evidence", AskTemplateRenderer.renderEvidenceBlock(evidence),
                "evidenceItems", evidence);
        return llmProvider.complete(new LlmRequest(ASK_ANSWER_TEMPLATE, variables,
                properties.getAsk().getAnswerTemperature())).content();
    }

    public boolean llmAvailable() {
        return llmProvider.isAvailable();
    }
}
