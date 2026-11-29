package com.nexus.ai.ask;

import org.junit.jupiter.api.Test;

import java.util.List;

import com.nexus.ai.dto.EvidenceItem;
import com.nexus.ai.dto.ScoredEvidence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 引用解析验证：编号改写为 [n]、只认证据清单内编号、无引用不输出结论、模型明确说没找到。
 */
class AnswerCitationResolverTest {

    private final ScoredEvidence fact = new ScoredEvidence(new EvidenceItem(EvidenceItem.TYPE_FACT, 123L, 45L,
            "warranty-invoice.pdf", "ThinkPad X1", "warranty_until", "warranty_until=2027-06-01",
            "保修截止 2027-06-01", null, 0.95, null, false), 3.0);
    private final ScoredEvidence event = new ScoredEvidence(new EvidenceItem(EvidenceItem.TYPE_EVENT, 7L, 45L,
            "schedule.pdf", "毕业设计", "contract", "开题答辩", "开题答辩安排", null, null, null, true), 2.0);
    private final ScoredEvidence chunk = new ScoredEvidence(new EvidenceItem(EvidenceItem.TYPE_CHUNK, 9L, 46L,
            "invoice.txt", null, null, "发票抬头：张三", "发票抬头：张三 金额 8999", null, null, 2, false), 1.0);

    @Test
    void labelsAreRewrittenToOrderedCitationNumbers() {
        AnswerCitationResolver.ResolvedAnswer resolved = AnswerCitationResolver.resolve(
                "保修到期日是 2027-06-01[45|123]，开题答辩在 12 月[45|evt_7]，发票信息见[46|chk_9]，再次引用保修[45|123]。",
                List.of(fact, event, chunk));

        assertTrue(resolved.hasCitations());
        assertEquals("保修到期日是 2027-06-01[1]，开题答辩在 12 月[2]，发票信息见[3]，再次引用保修[1]。", resolved.answer());
        assertEquals(List.of(fact, event, chunk), resolved.cited());
    }

    @Test
    void unknownOrHallucinatedLabelsAreNotCited() {
        AnswerCitationResolver.ResolvedAnswer resolved = AnswerCitationResolver.resolve(
                "某结论[999|999] 与保修[45|123] 混杂 [普通方括号]", List.of(fact));

        assertEquals(1, resolved.cited().size());
        assertEquals(fact, resolved.cited().get(0));
        assertTrue(resolved.answer().contains("[1]"));
        assertTrue(resolved.answer().contains("[999|999]"), "未知编号不得改写成合法引用");
        assertTrue(resolved.answer().contains("[普通方括号]"), "普通方括号原样保留");
    }

    @Test
    void modelDroppingSourceIdStillResolvesFactId() {
        AnswerCitationResolver.ResolvedAnswer resolved = AnswerCitationResolver.resolve(
                "保修到期日是 2027-06-01 [123]，答辩见 [EVT_7]。", List.of(fact, event));

        assertEquals(2, resolved.cited().size());
        assertEquals("保修到期日是 2027-06-01 [1]，答辩见 [2]。", resolved.answer());
    }

    @Test
    void outputWithoutAnyValidCitationIsRejected() {
        AnswerCitationResolver.ResolvedAnswer resolved = AnswerCitationResolver.resolve(
                "保修到期日是 2027-06-01（没有任何引用）。", List.of(fact));

        assertFalse(resolved.hasCitations());
        assertEquals("", resolved.answer());
    }

    @Test
    void explicitNoEvidenceAnswerDropsConclusions() {
        AnswerCitationResolver.ResolvedAnswer resolved = AnswerCitationResolver.resolve(
                "资料中没有找到相关内容。", List.of(fact));

        assertEquals(AskTemplateRenderer.NO_EVIDENCE_ANSWER, resolved.answer());
        assertTrue(resolved.cited().isEmpty());
    }

    @Test
    void nullOrBlankOutputIsRejected() {
        assertFalse(AnswerCitationResolver.resolve(null, List.of(fact)).hasCitations());
        assertFalse(AnswerCitationResolver.resolve("   ", List.of(fact)).hasCitations());
    }

    @Test
    void labelFormatFollowsContract() {
        assertEquals("[45|123]", fact.item().label());
        assertEquals("[45|evt_7]", event.item().label());
        assertEquals("[46|chk_9]", chunk.item().label());
        assertEquals("fact", fact.item().citationType());
        assertEquals("source", chunk.item().citationType());
    }
}
