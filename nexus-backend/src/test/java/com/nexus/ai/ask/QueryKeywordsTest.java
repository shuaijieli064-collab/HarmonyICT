package com.nexus.ai.ask;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 问句关键词抽取验证：不依赖分词插件也能把「保修」映射到 predicate 片段，停用词不产生噪音。
 */
class QueryKeywordsTest {

    @Test
    void warrantyQuestionExpandsPredicateSynonymsAndDropsStopWords() {
        QueryKeywords.Query query = QueryKeywords.analyze("我的笔记本保修什么时候到期？");

        assertTrue(query.dateIntent());
        assertFalse(query.amountIntent());
        assertTrue(terms(query).contains("warranty"), "保修 应映射为 warranty 谓词片段: " + terms(query));
        assertTrue(terms(query).contains("until"), "到期 应映射为 until/end 类谓词片段: " + terms(query));
        assertTrue(terms(query).contains("笔记本"), "名词应保留: " + terms(query));
        for (String term : terms(query)) {
            assertFalse(term.equals("什么") || term.equals("时候") || term.equals("我的"), "停用词不得进入关键词: " + term);
        }
        assertTrue(query.keywords().size() <= QueryKeywords.MAX_KEYWORDS);
    }

    @Test
    void predicateExpansionKeywordsCarryHigherWeight() {
        List<QueryKeywords.Keyword> keywords = QueryKeywords.analyze("预算多少钱").keywords();

        QueryKeywords.Keyword expansion = keywords.stream().filter(QueryKeywords.Keyword::predicateExpansion)
                .findFirst().orElseThrow();
        QueryKeywords.Keyword plain = keywords.stream().filter(k -> !k.predicateExpansion())
                .findFirst().orElseThrow();
        assertEquals("budget", expansion.term());
        assertTrue(expansion.weight() > plain.weight(), "谓词展开权重应高于普通关键词，便于强词召回");
    }

    @Test
    void asciiTokensAreKeptWholeForModelNames() {
        QueryKeywords.Query query = QueryKeywords.analyze("ThinkPad X1 多少钱买的？");

        assertTrue(terms(query).contains("thinkpad"));
        assertTrue(terms(query).contains("x1"));
        assertTrue(query.amountIntent());
    }

    @Test
    void longChineseRunProducesSlidingWindows() {
        QueryKeywords.Query query = QueryKeywords.analyze("提交毕业设计中期答辩材料的截止日期");

        List<String> all = terms(query);
        assertTrue(all.contains("提交毕业设计"), "名词短语应整段保留: " + all);
        assertTrue(all.contains("毕业设计"), "4 字窗应命中实体名: " + all);
        assertTrue(all.contains("答辩材料"), "停用字「中」切分后的后段应整段保留: " + all);
        assertTrue(all.stream().anyMatch(t -> t.length() == 3), "长串应产生 3 字滑窗: " + all);
        assertTrue(all.contains("deadline") && all.contains("until"), "截止 应展开为截止类谓词: " + all);
    }

    @Test
    void normalizeHandlesFullWidthAndPunctuation() {
        assertEquals("thinkpad x1 保修", QueryKeywords.normalize("ＴｈｉｎｋＰａｄ　Ｘ１，保修！"));
        assertEquals("", QueryKeywords.normalize(null));
    }

    @Test
    void pureStopWordQuestionYieldsNoKeywords() {
        assertTrue(QueryKeywords.analyze("我的资料有哪些？").keywords().isEmpty());
    }

    private List<String> terms(QueryKeywords.Query query) {
        return query.keywords().stream().map(QueryKeywords.Keyword::term).toList();
    }
}
