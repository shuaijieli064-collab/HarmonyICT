package com.nexus.ask.service.impl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import com.nexus.ai.ask.AskAnswerGenerator;
import com.nexus.ai.ask.AskTemplateRenderer;
import com.nexus.ai.ask.EvidenceReranker;
import com.nexus.ai.dto.EvidenceItem;
import com.nexus.ai.dto.ScoredEvidence;
import com.nexus.ask.dto.AskRequest;
import com.nexus.ask.dto.AskResponse;
import com.nexus.ask.dto.Citation;
import com.nexus.ask.retrieval.EvidenceRetriever;
import com.nexus.ask.service.AskService;
import com.nexus.common.exception.BizException;
import com.nexus.common.result.ResultCode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 问答编排验证（A-5 降级 + 红线）：无证据、模型失败、模型无引用、模型说没找到、正常引用。
 */
@ExtendWith(MockitoExtension.class)
class AskServiceImplTest {

    @Mock
    private EvidenceRetriever retriever;

    @Mock
    private EvidenceReranker reranker;

    @Mock
    private AskAnswerGenerator answerGenerator;

    private AskServiceImpl service;

    private final ScoredEvidence warranty = new ScoredEvidence(new EvidenceItem(EvidenceItem.TYPE_FACT, 123L, 45L,
            "warranty-invoice.pdf", "ThinkPad X1", "warranty_until", "warranty_until=2027-06-01",
            "保修截止 2027-06-01", null, 0.9, null, false), 3.0);
    private final ScoredEvidence price = new ScoredEvidence(new EvidenceItem(EvidenceItem.TYPE_FACT, 124L, 45L,
            "warranty-invoice.pdf", "ThinkPad X1", "price", "price=8999 CNY",
            "价格 8999", null, 0.9, null, false), 2.0);

    @BeforeEach
    void setUp() {
        service = new AskServiceImpl(retriever, reranker, answerGenerator);
    }

    @Test
    void noEvidenceReturnsNotFoundWithoutCallingLlm() {
        when(retriever.retrieve(eq(1L), anyString())).thenReturn(List.of());

        AskService.AskOutcome outcome = service.ask(1L, new AskRequest("我今天吃什么"));

        assertEquals(AskTemplateRenderer.NO_EVIDENCE_ANSWER, outcome.response().answer());
        assertEquals(0.0, outcome.response().confidence());
        assertTrue(outcome.response().citations().isEmpty());
        assertFalse(outcome.degraded());
        verify(answerGenerator, never()).generate(anyString(), any());
        assertNotNull(outcome.response().retrievedAt());
    }

    @Test
    void llmFailureDegradesToTemplateAnswerWithEvidenceList() {
        when(retriever.retrieve(eq(1L), anyString())).thenReturn(List.of(warranty.item(), price.item()));
        when(reranker.rerank(anyString(), any())).thenReturn(List.of(warranty, price));
        when(answerGenerator.generate(anyString(), any()))
                .thenThrow(new BizException(ResultCode.INTERNAL_ERROR, "MaaS 调用失败"));

        AskService.AskOutcome outcome = service.ask(1L, new AskRequest("笔记本保修什么时候到期"));
        AskResponse response = outcome.response();

        assertTrue(outcome.degraded());
        assertTrue(response.answer().startsWith(AskTemplateRenderer.DEGRADED_ANSWER_PREFIX));
        assertTrue(response.answer().contains("[1]") && response.answer().contains("[2]"), response.answer());
        assertEquals(2, response.citations().size());
        Citation first = response.citations().get(0);
        assertEquals("fact", first.type());
        assertEquals(123L, first.id());
        assertEquals("warranty_until=2027-06-01", first.snippet());
        assertEquals(45L, first.sourceId());
        assertEquals("warranty-invoice.pdf", first.sourceName());
        assertTrue(response.confidence() > 0 && response.confidence() < 1);
    }

    @Test
    void modelOutputWithoutCitationIsDiscarded() {
        when(retriever.retrieve(eq(1L), anyString())).thenReturn(List.of(warranty.item()));
        when(reranker.rerank(anyString(), any())).thenReturn(List.of(warranty));
        when(answerGenerator.generate(anyString(), any())).thenReturn("保修到期日是 2027-06-01（没有任何引用标记）");

        AskService.AskOutcome outcome = service.ask(1L, new AskRequest("保修什么时候到期"));

        assertTrue(outcome.degraded(), "无引用的模型输出不得作为结论输出");
        assertTrue(outcome.response().answer().startsWith(AskTemplateRenderer.DEGRADED_ANSWER_PREFIX));
        assertEquals(1, outcome.response().citations().size());
    }

    @Test
    void modelSayingNotFoundYieldsNoCitationAndZeroConfidence() {
        when(retriever.retrieve(eq(1L), anyString())).thenReturn(List.of(warranty.item()));
        when(reranker.rerank(anyString(), any())).thenReturn(List.of(warranty));
        when(answerGenerator.generate(anyString(), any())).thenReturn("资料中没有找到相关内容。");

        AskService.AskOutcome outcome = service.ask(1L, new AskRequest("我家猫几岁了"));

        assertFalse(outcome.degraded());
        assertEquals(AskTemplateRenderer.NO_EVIDENCE_ANSWER, outcome.response().answer());
        assertTrue(outcome.response().citations().isEmpty());
        assertEquals(0.0, outcome.response().confidence());
    }

    @Test
    void normalFlowReturnsCitedAnswerWithMarkers() {
        when(retriever.retrieve(eq(1L), anyString())).thenReturn(List.of(warranty.item(), price.item()));
        when(reranker.rerank(anyString(), any())).thenReturn(List.of(warranty, price));
        when(answerGenerator.generate(anyString(), any()))
                .thenReturn("你的笔记本保修到期日是 2027-06-01[45|123]。");

        AskService.AskOutcome outcome = service.ask(1L, new AskRequest("笔记本保修什么时候到期"));
        AskResponse response = outcome.response();

        assertFalse(outcome.degraded());
        assertEquals("你的笔记本保修到期日是 2027-06-01[1]。", response.answer());
        assertEquals(1, response.citations().size(), "只带被引用的证据");
        assertEquals(123L, response.citations().get(0).id());
        assertTrue(response.confidence() > 0.6 && response.confidence() <= 0.99, "置信度=" + response.confidence());
        assertTrue(response.retrievedAt().isBefore(Instant.now().plusSeconds(1)));
    }

    @Test
    void confidenceIsBoundedAndZeroWithoutCitation() {
        assertEquals(0.0, AskServiceImpl.computeConfidence(List.of(warranty), List.of(), false));
        double low = AskServiceImpl.computeConfidence(
                List.of(new ScoredEvidence(warranty.item(), 5.0)), List.of(new ScoredEvidence(warranty.item(), 1.0)), true);
        double high = AskServiceImpl.computeConfidence(List.of(warranty), List.of(warranty), false);
        assertTrue(low >= 0.05 && low < high, "低相关 + 降级应低于高相关: " + low + " vs " + high);
        assertTrue(high <= 0.99);
    }
}
