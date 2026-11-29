package com.nexus.ask;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 隔离与引用可追溯验收（A-6 / P0-1 DoD）：
 * 跨账号问题返回空证据、不泄漏任何数据；引用可回指到当前用户自己的事实/来源，他人访问一律拒绝。
 */
class AskIsolationIntegrationTest extends AskIntegrationSupport {

    private static final String QUESTION = "ThinkPad X1 的保修什么时候到期？";

    @Test
    void crossAccountQuestionReturnsNoEvidence() throws Exception {
        String owner = register();
        String outsider = register();
        long laptop = createEntity(owner, "asset", "ThinkPad X1");
        createFact(owner, laptop, "warranty_until", "2027-06-01", "date", null,
                "2027-06-01T00:00:00Z", "保修截止 2027-06-01（仅属于 owner）");

        // owner 能答且有引用
        JsonNode own = ask(owner, QUESTION);
        assertTrue(own.path("data").path("citations").size() >= 1, "owner 应有引用: " + own);
        assertTrue(own.path("data").path("answer").asText().contains("2027-06-01"), own.toString());

        // 他人问同一个问题：空证据、无结论、无任何泄漏字段
        JsonNode foreign = ask(outsider, QUESTION);
        assertEquals(0, foreign.path("code").asInt());
        assertEquals("资料中没有找到相关内容。", foreign.path("data").path("answer").asText());
        assertTrue(foreign.path("data").path("citations").isEmpty(), "跨账号必须返回空证据: " + foreign);
        assertEquals(0.0, foreign.path("data").path("confidence").asDouble(), 0.0001);
        assertFalse(foreign.toString().contains("仅属于 owner"), "不得泄漏他人证据文本");
        assertFalse(foreign.toString().contains("ThinkPad"), "不得泄漏他人实体名");
        assertNotEquals(own, foreign);

        // 他人账号里有自己的无关数据时，仍不得借由关键词召回 owner 的记录
        long diary = createEntity(outsider, "document", "读书笔记");
        createFact(outsider, diary, "name", "读书笔记", "string", null, null, null);
        JsonNode still = ask(outsider, QUESTION);
        assertTrue(still.path("data").path("citations").isEmpty(), "跨账号召回必须为空: " + still);
    }

    @Test
    void citationsResolveOnlyForOwner() throws Exception {
        String owner = register();
        String outsider = register();
        long sourceId = uploadText(owner, "warranty-invoice.txt",
                "电子发票\n发票抬头：个人\n商品：ThinkPad X1\n金额：8999.00 元\n保修截止：2027-06-01");
        // 实体名避开上传抽取可能自动创建的「ThinkPad X1」，防止同名冲突
        long laptop = createEntity(owner, "asset", "联想笔记本");
        createFact(owner, laptop, "warranty_until", "2027-06-01", "date", null,
                "2027-06-01T00:00:00Z", "保修截止 2027-06-01", sourceId);

        JsonNode own = ask(owner, "联想笔记本的保修什么时候到期？");
        JsonNode citations = own.path("data").path("citations");
        assertTrue(citations.size() >= 1);
        for (JsonNode citation : citations) {
            assertEquals(sourceId, citation.path("sourceId").asLong(), "引用应回指上传的来源: " + citation);
            assertEquals("warranty-invoice.txt", citation.path("sourceName").asText());

            String path = switch (citation.path("type").asText()) {
                case "fact" -> "/api/v1/facts/" + citation.path("id").asLong();
                case "source" -> "/api/v1/sources/" + citation.path("sourceId").asLong();
                default -> "/api/v1/events/" + citation.path("id").asLong();
            };
            assertEquals(0, getJson(path, owner).path("code").asInt(), "owner 应能点开引用: " + path);
            assertNotEquals(0, getJson(path, outsider).path("code").asInt(), "他人不得访问该引用: " + path);
        }
    }
}
