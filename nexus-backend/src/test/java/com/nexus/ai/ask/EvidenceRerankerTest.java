package com.nexus.ai.ask;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.ai.LlmProvider;
import com.nexus.ai.config.AiProperties;
import com.nexus.ai.dto.EvidenceItem;
import com.nexus.ai.dto.LlmRequest;
import com.nexus.ai.dto.ScoredEvidence;
import com.nexus.common.exception.BizException;
import com.nexus.common.result.ResultCode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 重排验证：词面排序恒可用；MaaS 失败回退词面；模型排序生效但不丢候选；候选少/开关关闭不调模型。
 */
class EvidenceRerankerTest {

    private LlmProvider llmProvider;
    private AiProperties properties;
    private EvidenceReranker reranker;

    @BeforeEach
    void setUp() {
        llmProvider = mock(LlmProvider.class);
        properties = new AiProperties();
        reranker = new EvidenceReranker(llmProvider, properties, new ObjectMapper());
    }

    private EvidenceItem fact(long id, String subject, String predicate, String value, boolean entityMatched) {
        return new EvidenceItem(EvidenceItem.TYPE_FACT, id, 45L, "invoice.pdf", subject, predicate,
                predicate + "=" + value, "证据 " + value, null, 0.9, null, entityMatched);
    }

    @Test
    void lexicalOrderingPutsPredicateIntentMatchFirst() {
        List<EvidenceItem> candidates = List.of(
                fact(1, "ThinkPad X1", "price", "8999", false),
                fact(2, "ThinkPad X1", "warranty_until", "2027-06-01", false),
                fact(3, "Netflix", "subscription_price", "68", false),
                new EvidenceItem(EvidenceItem.TYPE_CHUNK, 9L, 46L, "note.txt", null, null,
                        "笔记本保修说明见随附发票", "笔记本保修说明见随附发票", null, null, 1, false));

        List<ScoredEvidence> reranked = reranker.rerank("我的笔记本保修什么时候到期？", candidates);

        assertEquals(1, reranked.size(), "只问保修时，订阅价格与弱相关原文不占引用位: " + describe(reranked));
        assertEquals(2L, reranked.get(0).item().id(), "问保修到期应把 warranty_until 排第一");
        verify(llmProvider, never()).complete(any());
    }

    @Test
    void entityMentionInQuestionDominates() {
        List<EvidenceItem> candidates = List.of(
                fact(1, "Netflix", "subscription_price", "68", false),
                fact(2, "ThinkPad X1", "price", "8999", true),
                fact(3, "ThinkPad X1", "brand", "Lenovo", true));

        List<ScoredEvidence> reranked = reranker.rerank("ThinkPad X1 多少钱买的？", candidates);

        assertEquals(1, reranked.size(), "实体点名 + 问金额 → 只保留 price 事实: " + describe(reranked));
        assertEquals(2L, reranked.get(0).item().id());
        assertEquals("price", reranked.get(0).item().predicate());
    }

    @Test
    void lowScoredTimeFactsAreCutOffWhenTopicIsSpecific() {
        List<EvidenceItem> candidates = List.of(
                fact(1, "英语六级成绩单", "certificate_valid_until", "2026-12-10", false),
                fact(2, "ThinkPad X1", "warranty_until", "2027-06-01", false),
                fact(3, "Netflix", "subscription_end_at", "2026-12-15", false),
                fact(4, "提交周报", "task_due_at", "2026-11-30", false));

        List<ScoredEvidence> reranked = reranker.rerank("我的证书什么时候过期？", candidates);

        assertEquals(1, reranked.size(), "只问证书时，保修/订阅/任务到期不应占用引用位: " + describe(reranked));
        assertEquals("certificate_valid_until", reranked.get(0).item().predicate());
    }

    @Test
    void topiclessDateQuestionKeepsAllDeadlineLikeFacts() {
        List<EvidenceItem> candidates = List.of(
                fact(2, "ThinkPad X1", "warranty_until", "2027-06-01", false),
                fact(3, "Netflix", "subscription_end_at", "2026-12-15", false));

        List<ScoredEvidence> reranked = reranker.rerank("有什么东西快到期了？", candidates);

        assertEquals(2, reranked.size(), "没有限定主题时应保留各类到期事实: " + describe(reranked));
    }

    @Test
    void llmFailureFallsBackToLexicalOrder() {
        List<EvidenceItem> candidates = sevenWarrantyFacts();
        when(llmProvider.isAvailable()).thenReturn(true);
        when(llmProvider.complete(any())).thenThrow(new BizException(ResultCode.INTERNAL_ERROR, "timeout"));

        List<ScoredEvidence> reranked = reranker.rerank("我的设备保修什么时候到期？", candidates);

        assertEquals(properties.getAsk().getTopK(), reranked.size(), "失败后仍按 topK 截取");
        assertEquals(candidates.get(0).id(), reranked.get(0).item().id(), "失败后保持词面顺序");
        assertTrue(reranked.stream().allMatch(s -> "warranty_until".equals(s.item().predicate())));
    }

    @Test
    void llmOrderIsAppliedAndMissingCandidatesAppended() {
        List<EvidenceItem> candidates = sevenWarrantyFacts();
        String first = candidates.get(5).label();
        when(llmProvider.isAvailable()).thenReturn(true);
        when(llmProvider.complete(any())).thenReturn(
                new LlmRequest.LlmResponse("{\"order\":[" + quote(first) + ",\"[45|999]\"]}", "m", Map.of()));

        List<ScoredEvidence> reranked = reranker.rerank("我的设备保修什么时候到期？", candidates);

        assertEquals(candidates.get(5).id(), reranked.get(0).item().id(), "模型置顶的候选排第一");
        assertEquals(properties.getAsk().getTopK(), reranked.size(), "不因重排丢候选（截到 topK）");
    }

    @Test
    void fewCandidatesSkipLlmCall() {
        when(llmProvider.isAvailable()).thenReturn(true);

        reranker.rerank("保修什么时候到期", List.of(fact(1, "X", "warranty_until", "2027-06-01", false),
                fact(2, "X", "price", "100", false)));

        verify(llmProvider, never()).complete(any());
    }

    @Test
    void rerankSwitchOffSkipsLlmCall() {
        properties.getAsk().setRerankEnabled(false);
        when(llmProvider.isAvailable()).thenReturn(true);

        reranker.rerank("我的设备保修什么时候到期？", sevenWarrantyFacts());

        verify(llmProvider, never()).complete(any());
    }

    @Test
    void emptyCandidatesReturnEmpty() {
        assertTrue(reranker.rerank("任意问题", List.of()).isEmpty());
    }

    /** 7 条同等相关的保修事实：得分接近，全部通过相对截断，用于触发 MaaS 重排路径 */
    private List<EvidenceItem> sevenWarrantyFacts() {
        List<EvidenceItem> list = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            list.add(fact(i, "设备" + i, "warranty_until", "2027-0" + i + "-01", false));
        }
        return list;
    }


    private String quote(String value) {
        return "\"" + value + "\"";
    }

    private String describe(List<ScoredEvidence> reranked) {
        return reranked.stream().map(s -> s.item().predicate()).toList().toString();
    }
}
