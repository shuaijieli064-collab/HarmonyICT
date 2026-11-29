package com.nexus.ask;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * POST /api/v1/ask 契约测试（A-3）：返回体严格按冻结契约 answer/confidence/citations/retrievedAt，
 * 参数校验与认证行为和其他接口一致。
 */
class AskControllerContractTest extends AskIntegrationSupport {

    private static final List<String> DATA_FIELDS = List.of("answer", "citations", "confidence", "retrievedAt");
    private static final List<String> CITATION_FIELDS = List.of("id", "snippet", "sourceId", "sourceName", "type");

    @Test
    void responseShapeMatchesFrozenContract() throws Exception {
        String token = register();
        long laptop = createEntity(token, "asset", "ThinkPad X1");
        createFact(token, laptop, "warranty_until", "2027-06-01", "date", null,
                "2027-06-01T00:00:00Z", "保修截止 2027-06-01");

        JsonNode body = ask(token, "我的笔记本保修什么时候到期？");
        assertEquals(0, body.path("code").asInt(), "问答失败: " + body);
        JsonNode data = body.path("data");
        assertEquals(DATA_FIELDS, sortedFieldNames(data), "返回体字段必须且只能是契约四字段");
        assertFalse(data.path("answer").asText().isBlank());
        double confidence = data.path("confidence").asDouble();
        assertTrue(confidence >= 0 && confidence <= 1, "confidence 须在 0-1: " + confidence);
        assertTrue(data.path("retrievedAt").asText().matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z"),
                "retrievedAt 须为 ISO 8601 UTC 秒级: " + data.path("retrievedAt").asText());

        assertTrue(data.path("citations").isArray());
        assertTrue(data.path("citations").size() >= 1, "应有引用: " + data);
        for (JsonNode citation : data.path("citations")) {
            assertEquals(CITATION_FIELDS, sortedFieldNames(citation), "citation 字段必须且只能是契约五字段");
            assertTrue(List.of("fact", "event", "source").contains(citation.path("type").asText()));
            assertTrue(citation.path("id").asLong() > 0);
            assertFalse(citation.path("snippet").asText().isBlank());
        }
    }

    @Test
    void blankOrMissingQuestionRejected() throws Exception {
        String token = register();

        assertEquals(90001, askRaw(token, "{\"question\":\"   \"}").path("code").asInt());
        assertEquals(90001, askRaw(token, "{}").path("code").asInt());
        assertEquals(90001, askRaw(token, "not json").path("code").asInt());
    }

    @Test
    void overlongQuestionRejected() throws Exception {
        String token = register();
        String tooLong = "问".repeat(501);

        assertEquals(90001, askRaw(token, "{\"question\":\"" + tooLong + "\"}").path("code").asInt());
    }

    @Test
    void unauthenticatedRequestRejected() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"我的保修什么时候到期\"}"))
                .andReturn();
        assertEquals(401, result.getResponse().getStatus(), "未登录必须被拒绝");
    }

    private static List<String> sortedFieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        Iterator<String> fields = node.fieldNames();
        while (fields.hasNext()) {
            names.add(fields.next());
        }
        Collections.sort(names);
        return names;
    }
}
