package com.nexus.ask.service.impl;

import java.time.Instant;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.nexus.ai.ask.AskAnswerGenerator;
import com.nexus.ai.ask.AskTemplateRenderer;
import com.nexus.ai.ask.AnswerCitationResolver;
import com.nexus.ai.ask.EvidenceReranker;
import com.nexus.ai.dto.EvidenceItem;
import com.nexus.ai.dto.ScoredEvidence;
import com.nexus.ask.dto.AskRequest;
import com.nexus.ask.dto.AskResponse;
import com.nexus.ask.dto.Citation;
import com.nexus.ask.retrieval.EvidenceRetriever;
import com.nexus.ask.service.AskService;

/**
 * Ask NEXUS 编排：检索召回（A-4）→ 重排（B-2）→ 生成回答（B-1）→ 引用解析 → 置信度。
 *
 * 降级与红线落地：
 * - 无候选证据：直接回答「资料中没有找到相关内容。」，confidence=0，citations 为空；
 * - LlmProvider 异常/超时/未配置：改走模板回答 + 证据列表，标记 degraded，页面不白屏（A-5）；
 * - 模型输出中没有任何可识别的证据编号：丢弃模型输出，改走模板（无引用不输出结论）；
 * - 模型明确回答「资料中没有找到」：不保留任何结论，citations 为空。
 */
@Service
public class AskServiceImpl implements AskService {

    private static final Logger log = LoggerFactory.getLogger(AskServiceImpl.class);

    private final EvidenceRetriever retriever;
    private final EvidenceReranker reranker;
    private final AskAnswerGenerator answerGenerator;

    public AskServiceImpl(EvidenceRetriever retriever, EvidenceReranker reranker,
                           AskAnswerGenerator answerGenerator) {
        this.retriever = retriever;
        this.reranker = reranker;
        this.answerGenerator = answerGenerator;
    }

    @Override
    public AskOutcome ask(Long userId, AskRequest request) {
        Instant retrievedAt = Instant.now();
        String question = request.question().strip();
        List<EvidenceItem> candidates = retriever.retrieve(userId, question);
        if (candidates.isEmpty()) {
            log.info("Ask 无证据 userId={} candidates=0", userId);
            return new AskOutcome(new AskResponse(AskTemplateRenderer.NO_EVIDENCE_ANSWER, 0.0, List.of(), retrievedAt), false);
        }

        List<ScoredEvidence> top = reranker.rerank(question, candidates);

        AnswerCitationResolver.ResolvedAnswer resolved = null;
        try {
            resolved = AnswerCitationResolver.resolve(answerGenerator.generate(question, top), top);
        } catch (Exception e) {
            // 只记录异常信息，不记录问题与模型输出（用户资料不进日志）
            log.warn("Ask 模型生成失败，降级模板回答 userId={} reason={}", userId, e.getMessage());
        }
        boolean degraded = false;
        if (resolved == null
                || (!resolved.hasCitations() && !AskTemplateRenderer.NO_EVIDENCE_ANSWER.equals(resolved.answer()))) {
            // 模型不可用，或输出里没有任何可识别的证据编号（无引用不输出结论）→ 模板回答 + 证据列表
            resolved = AnswerCitationResolver.resolve(AskTemplateRenderer.renderDegradedAnswer(top), top);
            degraded = true;
        }

        List<ScoredEvidence> cited = resolved.cited();
        List<Citation> citations = cited.stream()
                .map(s -> toCitation(s.item()))
                .toList();
        double confidence = computeConfidence(top, cited, degraded);
        log.info("Ask 完成 userId={} candidates={} top={} cited={} degraded={}",
                userId, candidates.size(), top.size(), citations.size(), degraded);
        return new AskOutcome(new AskResponse(resolved.answer(), confidence, citations, retrievedAt), degraded);
    }

    private Citation toCitation(EvidenceItem item) {
        return new Citation(item.citationType(), item.id(), item.snippet(), item.sourceId(), item.sourceName());
    }

    /**
     * 置信度 = 0.6 × 证据相关度 + 0.4 × 事实置信度；模板降级 ×0.85；无引用记 0。
     * 相关度取被引用证据得分相对最高分的均值，不取模型自报值。
     */
    static double computeConfidence(List<ScoredEvidence> top, List<ScoredEvidence> cited, boolean degraded) {
        if (cited.isEmpty()) {
            return 0.0;
        }
        double maxScore = top.stream().mapToDouble(ScoredEvidence::score).max().orElse(1.0);
        double relevance = 0;
        double factConfidence = 0;
        for (ScoredEvidence scored : cited) {
            relevance += maxScore <= 0 ? 0.5 : Math.min(1.0, scored.score() / maxScore);
            Double c = scored.item().confidence();
            factConfidence += c == null ? (EvidenceItem.TYPE_CHUNK.equals(scored.item().type()) ? 0.7 : 0.8) : c;
        }
        relevance /= cited.size();
        factConfidence /= cited.size();
        double confidence = 0.6 * relevance + 0.4 * factConfidence;
        if (degraded) {
            confidence *= 0.85;
        }
        return BigDecimal.valueOf(Math.max(0.05, Math.min(0.99, confidence)))
                .setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
