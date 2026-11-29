package com.nexus.ai.ask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.ai.LlmProvider;
import com.nexus.ai.config.AiProperties;
import com.nexus.ai.dto.EvidenceItem;
import com.nexus.ai.dto.LlmRequest;
import com.nexus.ai.dto.ScoredEvidence;

/**
 * 证据重排（最终版冲刺 B-2）。与 A-4 的边界：A 的检索层只负责按 user_id 召回候选，不排序；
 * 这里先做确定性的词面相关性打分（永远可用），候选数足够且 MaaS 可用时再调一次模型做语义重排。
 * 模型重排失败/超时/输出不合法 → 保留词面顺序，绝不因为重排失败而让问答失败。
 */
@Component
public class EvidenceReranker {

    public static final String ASK_RERANK_TEMPLATE = "ask-rerank";

    private static final Logger log = LoggerFactory.getLogger(EvidenceReranker.class);
    private static final Pattern DATE_PREDICATE =
            Pattern.compile("until|deadline|due|_end|renewal|expir|schedule|_at|valid|date|expiry");
    private static final Pattern AMOUNT_PREDICATE =
            Pattern.compile("price|budget|limit|cost|amount|fee");
    /** 相对截断阈值：低于最高分该比例的候选不进入回答 */
    static final double RELATIVE_CUTOFF = 0.65;

    private final LlmProvider llmProvider;
    private final AiProperties properties;
    private final ObjectMapper objectMapper;

    public EvidenceReranker(LlmProvider llmProvider, AiProperties properties, ObjectMapper objectMapper) {
        this.llmProvider = llmProvider;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    /**
     * @return 按相关性降序的证据，最多 topK 条（即回答最多携带的引用数）
     */
    public List<ScoredEvidence> rerank(String question, List<EvidenceItem> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        QueryKeywords.Query query = QueryKeywords.analyze(question);
        List<ScoredEvidence> scored = new ArrayList<>();
        for (EvidenceItem candidate : candidates) {
            scored.add(new ScoredEvidence(candidate, lexicalScore(candidate, query)));
        }
        scored.sort(Comparator.comparingDouble(ScoredEvidence::score).reversed());
        scored = cutoff(scored);

        AiProperties.Ask config = properties.getAsk();
        if (config.isRerankEnabled() && scored.size() >= config.getRerankMinCandidates()
                && llmProvider.isAvailable()) {
            try {
                scored = llmRerank(question, scored, config);
            } catch (Exception e) {
                // 只记录异常类型与候选数，不记录问题与证据内容（用户资料不进日志）
                log.warn("MaaS 重排失败，回退词面排序 candidates={} reason={}", scored.size(), e.getMessage());
            }
        }
        int limit = config.getTopK();
        return scored.size() > limit ? List.copyOf(scored.subList(0, limit)) : List.copyOf(scored);
    }

    /**
     * 相对截断：只保留得分不低于最高分 65% 的候选（至少留 1 条）。
     * 「保修什么时候到期」里「到期」会把订阅到期、任务截止也召回来，但它们得分明显低于保修事实，截掉后引用更聚焦。
     */
    static List<ScoredEvidence> cutoff(List<ScoredEvidence> sorted) {
        if (sorted.size() <= 1) {
            return sorted;
        }
        double threshold = sorted.get(0).score() * RELATIVE_CUTOFF;
        List<ScoredEvidence> kept = new ArrayList<>();
        for (ScoredEvidence scored : sorted) {
            if (scored.score() >= threshold) {
                kept.add(scored);
            }
        }
        return kept;
    }

    /** 纯词面相关性打分：关键词命中 + 谓词意图（问日期/问金额）+ 实体点名 + 证据类型/置信度微调 */
    static double lexicalScore(EvidenceItem item, QueryKeywords.Query query) {
        String text = item.scoringText();
        String predicate = item.predicate() == null ? "" : item.predicate().toLowerCase(Locale.ROOT);
        double score = 0;
        int hits = 0;
        for (QueryKeywords.Keyword keyword : query.keywords()) {
            if (keyword.predicateExpansion()) {
                if (predicate.contains(keyword.term())) {
                    score += keyword.weight();
                    hits++;
                }
                continue;
            }
            if (text.contains(keyword.term())) {
                score += keyword.weight();
                hits++;
                if (predicate.contains(keyword.term())) {
                    score += 0.3;
                }
            }
        }
        if (item.entityMatched()) {
            score += 2.0;
        }
        if (query.dateIntent() && DATE_PREDICATE.matcher(predicate).find()) {
            score += 1.2;
        }
        if (query.amountIntent() && AMOUNT_PREDICATE.matcher(predicate).find()) {
            score += 1.2;
        }
        if (EvidenceItem.TYPE_CHUNK.equals(item.type())) {
            score -= 0.3;
        } else if (EvidenceItem.TYPE_EVENT.equals(item.type())) {
            score -= 0.1;
        }
        score += (item.confidence() == null ? 0.6 : item.confidence()) * 0.3;
        score += 0.4 * hits / Math.max(1, query.keywords().size());
        score += 0.3 * Math.min(1.0, 60.0 / Math.max(1, text.length()));
        return score;
    }

    private List<ScoredEvidence> llmRerank(String question, List<ScoredEvidence> scored,
                                           AiProperties.Ask config) throws Exception {
        int headSize = Math.min(scored.size(), config.getRerankCandidateLimit());
        List<ScoredEvidence> head = scored.subList(0, headSize);
        String content = llmProvider.complete(new LlmRequest(ASK_RERANK_TEMPLATE,
                Map.of("question", question,
                        "candidates", AskTemplateRenderer.renderCandidateBlock(head),
                        "evidenceItems", List.copyOf(head)),
                0.0)).content();
        JsonNode order = parseJson(content).path("order");
        if (!order.isArray() || order.isEmpty()) {
            throw new IllegalStateException("重排输出缺少 order 数组");
        }

        Map<String, ScoredEvidence> byLabel = new LinkedHashMap<>();
        for (ScoredEvidence candidate : head) {
            byLabel.putIfAbsent(candidate.item().label().toUpperCase(Locale.ROOT), candidate);
        }
        List<ScoredEvidence> reordered = new ArrayList<>();
        List<ScoredEvidence> used = new ArrayList<>();
        for (JsonNode node : order) {
            ScoredEvidence hit = byLabel.get(node.asText("").strip().toUpperCase(Locale.ROOT).replace(" ", ""));
            if (hit != null && !used.contains(hit)) {
                used.add(hit);
                reordered.add(hit);
            }
        }
        // 模型漏掉的按词面顺序补回，不让任何候选凭空消失
        for (ScoredEvidence candidate : head) {
            if (!used.contains(candidate)) {
                reordered.add(candidate);
            }
        }
        for (int i = headSize; i < scored.size(); i++) {
            reordered.add(scored.get(i));
        }
        log.info("MaaS 重排完成 candidates={} modelOrdered={}", headSize, used.size());
        return reordered;
    }

    /** 容忍模型在 JSON 前后附带说明文字：截取第一个 { 到最后一个 } */
    private JsonNode parseJson(String content) throws Exception {
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalStateException("重排输出不是 JSON 对象");
        }
        return objectMapper.readTree(content.substring(start, end + 1));
    }
}
