package com.nexus.ask;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.ask.controller.AskController;
import com.nexus.world.entity.SourceChunk;
import com.nexus.world.mapper.SourceChunkMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Ask NEXUS 集成测试公共能力：注册、经公开 API 播种数据、提问。
 * 播种全部走 HTTP 接口而不是直接写库，保证与 C 端联调时看到的是同一条链路。
 */
@SpringBootTest(classes = com.nexus.api.NexusApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("local")
abstract class AskIntegrationSupport {

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected SourceChunkMapper chunkMapper;

    protected String register() throws Exception {
        String username = "ask_" + UUID.randomUUID().toString().substring(0, 8);
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username
                                + "\",\"password\":\"Test@123456\",\"nickname\":\"问答测试\"}"))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus());
        JsonNode body = parse(result);
        assertEquals(0, body.path("code").asInt(), "注册失败: " + body);
        return body.path("data").path("token").asText();
    }

    /** MockMvc 默认按 ISO-8859-1 解码响应体，中文需显式按 UTF-8 读 */
    protected JsonNode parse(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    protected long createEntity(String token, String entityType, String name) throws Exception {
        JsonNode data = postJson("/api/v1/entities", token, "{\"entityType\":\"" + entityType
                + "\",\"name\":\"" + name + "\"}").path("data");
        assertTrue(data.path("id").asLong() > 0, "实体创建失败: " + data);
        return data.path("id").asLong();
    }

    protected long createFact(String token, long subjectId, String predicate, String objectValue,
                              String valueType, String unit, String validUntil, String evidence) throws Exception {
        return createFact(token, subjectId, predicate, objectValue, valueType, unit, validUntil, evidence, null);
    }

    protected long createFact(String token, long subjectId, String predicate, String objectValue,
                              String valueType, String unit, String validUntil, String evidence,
                              Long sourceId) throws Exception {
        StringBuilder body = new StringBuilder("{\"subjectId\":" + subjectId
                + ",\"predicate\":\"" + predicate + "\",\"objectValue\":\"" + objectValue
                + "\",\"valueType\":\"" + valueType + "\",\"confidence\":0.95");
        if (unit != null) {
            body.append(",\"unit\":\"").append(unit).append("\"");
        }
        if (validUntil != null) {
            body.append(",\"validUntil\":\"").append(validUntil).append("\"");
        }
        if (evidence != null) {
            body.append(",\"evidence\":\"").append(evidence).append("\"");
        }
        if (sourceId != null) {
            body.append(",\"sourceId\":").append(sourceId);
        }
        body.append('}');
        JsonNode data = postJson("/api/v1/facts", token, body.toString()).path("data");
        assertTrue(data.path("id").asLong() > 0, "事实创建失败: " + data);
        return data.path("id").asLong();
    }

    protected long createEvent(String token, Long entityId, String eventType, String title,
                               String description, String occurredAt) throws Exception {
        String body = "{\"entityId\":" + (entityId == null ? "null" : entityId)
                + ",\"eventType\":\"" + eventType + "\",\"title\":\"" + title
                + "\",\"description\":\"" + description + "\",\"occurredAt\":\"" + occurredAt + "\"}";
        JsonNode data = postJson("/api/v1/events", token, body).path("data");
        assertTrue(data.path("id").asLong() > 0, "事件创建失败: " + data);
        return data.path("id").asLong();
    }

    protected long uploadText(String token, String fileName, String content) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", fileName, MediaType.TEXT_PLAIN_VALUE,
                content.getBytes(StandardCharsets.UTF_8));
        MvcResult result = mockMvc.perform(multipart("/api/v1/sources/upload").file(file)
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus());
        JsonNode body = parse(result);
        assertEquals(0, body.path("code").asInt(), "上传失败: " + body);
        long sourceId = body.path("data").path("sourceId").asLong();
        // 上传触发异步抽取，等待分片落库（最多 5 秒）
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            Long count = chunkMapper.selectCount(new com.baomidou.mybatisplus.core.conditions.query
                    .LambdaQueryWrapper<SourceChunk>().eq(SourceChunk::getSourceId, sourceId));
            if (count != null && count > 0) {
                return sourceId;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("5 秒内未写入原文分片 sourceId=" + sourceId);
    }

    /** 提问并返回完整响应体（Result 包装） */
    protected JsonNode ask(String token, String question) throws Exception {
        String payload = objectMapper.writeValueAsString(java.util.Map.of("question", question));
        return postJson("/api/v1/ask", token, payload);
    }

    protected JsonNode askRaw(String token, String json) throws Exception {
        return postJson("/api/v1/ask", token, json);
    }

    protected JsonNode getJson(String path, String token) throws Exception {
        MvcResult result = mockMvc.perform(get(path).header("Authorization", "Bearer " + token))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus());
        return parse(result);
    }

    protected JsonNode postJson(String path, String token, String body) throws Exception {
        MvcResult result = mockMvc.perform(withAuth(post(path), token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus(), "HTTP 状态异常: "
                + result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return parse(result);
    }

    protected MockHttpServletRequestBuilder withAuth(MockHttpServletRequestBuilder builder, String token) {
        return builder.header("Authorization", "Bearer " + token);
    }

    protected static List<String> citationSnippets(JsonNode response) {
        return java.util.stream.StreamSupport.stream(response.path("data").path("citations").spliterator(), false)
                .map(c -> c.path("snippet").asText())
                .toList();
    }

    protected static boolean anyCitationHasSnippetContaining(JsonNode response, String expected) {
        return citationSnippets(response).stream().anyMatch(s -> s.contains(expected));
    }

    protected static boolean anyCitationHasType(JsonNode response, String type) {
        for (JsonNode c : response.path("data").path("citations")) {
            if (type.equals(c.path("type").asText())) {
                return true;
            }
        }
        return false;
    }

    protected static boolean hasDegradedHeader(MvcResult result) {
        return "true".equals(result.getResponse().getHeader(AskController.DEGRADED_HEADER));
    }
}
