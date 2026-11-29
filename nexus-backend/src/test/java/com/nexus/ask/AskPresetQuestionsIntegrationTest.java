package com.nexus.ask;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 10 个预设问题验收（P0-1 DoD：保修、订阅、预算、截止日、证书、任务等全部能答且引用可点开）。
 * 本地 profile 为 mock 模式：回答由证据确定性生成，验证的是「检索命中 + 引用正确」；
 * MaaS 真实输出样本见 nexus-ai/ACCEPTANCE-RECORD.md。
 */
class AskPresetQuestionsIntegrationTest extends AskIntegrationSupport {

    /** {问题, 期望某条引用 snippet 含有的谓词} */
    static final List<String[]> PRESET_QUESTIONS = List.of(
            new String[]{"我的笔记本保修什么时候到期？", "warranty_until"},
            new String[]{"ThinkPad X1 是多少钱买的？", "price"},
            new String[]{"Netflix 每月的订阅费是多少？", "subscription_price"},
            new String[]{"我有哪些订阅快到期了？", "subscription_"},
            new String[]{"我的月度预算是多少？", "budget_limit"},
            new String[]{"考研目标什么时候截止？", "goal_deadline"},
            new String[]{"我的证书什么时候过期？", "certificate"},
            new String[]{"提交周报的截止时间是什么时候？", "task_due_at"},
            new String[]{"毕业设计项目的 deadline 是哪天？", "project_deadline"},
            new String[]{"机器学习课程每周什么时候上课？", "course_schedule"});

    @Test
    void tenPresetQuestionsAreAnswerableWithCitations() throws Exception {
        String token = register();
        seed(token);

        for (String[] preset : PRESET_QUESTIONS) {
            String question = preset[0];
            String expectedPredicate = preset[1];
            JsonNode body = ask(token, question);
            assertEquals(0, body.path("code").asInt(), "问答失败: " + question + " -> " + body);
            JsonNode data = body.path("data");
            assertTrue(data.path("citations").size() >= 1, "无引用: " + question + " -> " + data);
            assertTrue(anyCitationHasSnippetContaining(body, expectedPredicate),
                    "引用未命中 " + expectedPredicate + ": " + question + " -> " + citationSnippets(body));
            assertTrue(data.path("answer").asText().contains("[1]"), "回答应带可点引用标记: " + data.path("answer").asText());
            assertTrue(data.path("confidence").asDouble() > 0);

            // 引用可点开：每条 fact 引用都能被 owner 查到
            for (JsonNode citation : data.path("citations")) {
                if ("fact".equals(citation.path("type").asText())) {
                    assertEquals(0, getJson("/api/v1/facts/" + citation.path("id").asLong(), token).path("code").asInt());
                }
            }
        }
    }

    @Test
    void rawTextQuestionCitesSourceChunk() throws Exception {
        String token = register();
        long sourceId = uploadText(token, "huawei-invoice.txt",
                "电子发票\n发票抬头：个人用户张三\n销售方：华为云技术服务有限公司\n项目：云服务器续费\n金额：¥329.00\n开票日期：2026-11-20");

        JsonNode body = ask(token, "华为云发票的抬头是什么？");
        JsonNode citations = body.path("data").path("citations");
        assertTrue(anyCitationHasType(body, "source"), "应给出原文分片引用: " + body);
        for (JsonNode citation : citations) {
            if ("source".equals(citation.path("type").asText())) {
                assertEquals(sourceId, citation.path("sourceId").asLong());
                assertEquals("huawei-invoice.txt", citation.path("sourceName").asText());
                assertTrue(citation.path("snippet").asText().contains("发票抬头：个人用户张三"));
                assertEquals(0, getJson("/api/v1/sources/" + sourceId, token).path("code").asInt());
            }
        }
    }

    @Test
    void unanswerableQuestionIsHonestlyNotFound() throws Exception {
        String token = register();
        seed(token);

        JsonNode body = ask(token, "我家猫今天打了几只鸟？");

        assertEquals("资料中没有找到相关内容。", body.path("data").path("answer").asText(), body.toString());
        assertTrue(body.path("data").path("citations").isEmpty());
        assertEquals(0.0, body.path("data").path("confidence").asDouble(), 0.0001);
    }

    @Test
    void mockModeAnswerIsNotMarkedDegraded() throws Exception {
        String token = register();
        seed(token);
        String payload = objectMapper.writeValueAsString(java.util.Map.of("question", PRESET_QUESTIONS.get(0)[0]));

        MvcResult result = mockMvc.perform(withAuth(post("/api/v1/ask"), token)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(payload))
                .andReturn();

        assertEquals(0, parse(result).path("code").asInt());
        assertFalse("true".equals(result.getResponse().getHeader("X-Nexus-Ask-Degraded")),
                "mock 模式回答有引用，不应标记降级");
    }

    /** 演示数据集：覆盖保修/订阅/预算/截止日/证书/任务/课程七类预设问题 */
    private void seed(String token) throws Exception {
        long laptop = createEntity(token, "asset", "ThinkPad X1");
        createFact(token, laptop, "warranty_until", "2027-06-01", "date", null, "2027-06-01T00:00:00Z", "保修截止 2027-06-01");
        createFact(token, laptop, "price", "8999.00", "number", "CNY", null, "合计 ¥8999.00");
        createFact(token, laptop, "purchased_at", "2025-06-01", "date", null, null, "购买日期 2025-06-01");
        long phone = createEntity(token, "asset", "iPhone 15");
        createFact(token, phone, "warranty_until", "2026-12-20", "date", null, "2026-12-20T00:00:00Z", "保修截止 2026-12-20");

        long netflix = createEntity(token, "asset", "Netflix");
        createFact(token, netflix, "subscription_price", "68", "number", "CNY", null, "每月 ¥68");
        createFact(token, netflix, "subscription_cycle", "monthly", "string", null, null, "按月");
        createFact(token, netflix, "subscription_renewal_at", "2026-12-03", "date", null, "2026-12-03T00:00:00Z", "下次续费 2026-12-03");
        long music = createEntity(token, "asset", "网易云音乐");
        createFact(token, music, "subscription_price", "15", "number", "CNY", null, "每月 ¥15");
        createFact(token, music, "subscription_end_at", "2026-12-15", "date", null, "2026-12-15T00:00:00Z", "到期 2026-12-15");

        long me = createEntity(token, "person", "本人");
        createFact(token, me, "budget_limit", "3000", "number", "CNY", null, "月度预算 ¥3000");

        long cert = createEntity(token, "document", "英语六级成绩单");
        createFact(token, cert, "certificate_valid_until", "2026-12-10", "date", null, "2026-12-10T00:00:00Z", "有效期至 2026-12-10");

        long goal = createEntity(token, "event", "考研");
        createFact(token, goal, "goal_target", "考研初试 400 分", "string", null, null, "目标");
        createFact(token, goal, "goal_deadline", "2026-12-21", "date", null, "2026-12-21T00:00:00Z", "初试日期 2026-12-21");

        long project = createEntity(token, "event", "毕业设计");
        createFact(token, project, "project_deadline", "2026-12-25", "date", null, "2026-12-25T00:00:00Z", "答辩截止 2026-12-25");

        long task = createEntity(token, "event", "提交周报");
        createFact(token, task, "task_due_at", "2026-11-30T10:00:00Z", "datetime", null, "2026-11-30T10:00:00Z", "每周一 10 点前提交");
        createFact(token, task, "task_status", "pending", "string", null, null, null);

        long course = createEntity(token, "event", "机器学习课程");
        createFact(token, course, "course_name", "机器学习", "string", null, null, null);
        createFact(token, course, "course_schedule", "每周二 19:00", "string", null, null, "上课时间 每周二 19:00");

        long conf = createEntity(token, "event", "华为开发者大会");
        createEvent(token, conf, "career", "华为开发者大会 2026", " HDC 2026 主论坛", "2026-12-05T01:00:00Z");
    }
}
