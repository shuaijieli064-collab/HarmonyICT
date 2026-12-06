package com.nexus.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * P0 认证闭环收尾（真实容器验证）：未认证请求经完整 Security 过滤链后，
 * 401 必须携带契约 Result JSON（10105）而非空体——空体会让前端解析失败
 * 且无法识别认证失效跳登录（用户实测截图："响应解析失败（HTTP 401）"）。
 */
@SpringBootTest(classes = com.nexus.api.NexusApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("local")
class SecurityAuthEntryPointIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void unauthenticatedRequestReturnsContractJson10105() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/facts?page=1&pageSize=1"))
                .andReturn();

        assertEquals(401, result.getResponse().getStatus());
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(!body.isEmpty(), "响应体不得为空（空体导致前端解析失败）");
        JsonNode json = objectMapper.readTree(body);
        assertEquals(10105, json.get("code").asInt(), "未登录应返回契约 10105");
        assertEquals("未登录或令牌缺失", json.get("message").asText());
    }

    @Test
    void invalidTokenRequestAlsoReturnsContractJson() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/facts?page=1&pageSize=1")
                        .header("Authorization", "Bearer definitely-invalid-token"))
                .andReturn();

        assertEquals(401, result.getResponse().getStatus());
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(!body.isEmpty(), "无效 token 场景响应体也不得为空");
        JsonNode json = objectMapper.readTree(body);
        // 无效 token 由过滤器拒绝（10103）或匿名入口点（10105），两者均在 TOKEN_EXPIRED_CODES
        assertTrue(json.get("code").asInt() == 10103 || json.get("code").asInt() == 10105,
                "应返回认证失效契约码（10103/10105），实际: " + json);
    }
}