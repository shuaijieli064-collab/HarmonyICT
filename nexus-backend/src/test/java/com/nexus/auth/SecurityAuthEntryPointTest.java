package com.nexus.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P0 认证闭环收尾：未认证请求的 401 必须返回契约 Result JSON（10105）而非 Spring 默认空体。
 *
 * 为什么：空体导致前端 response.json() 解析失败 → 显示"响应解析失败（HTTP 401）"
 * 且不走 clearAuth/跳登录分支（该分支要求解析出 code）；契约 10105 在前端
 * TOKEN_EXPIRED_CODES 中，返回契约 JSON 后未登录/令牌失效会正确引导重新登录。
 */
class SecurityAuthEntryPointTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final SecurityConfig config = new SecurityConfig("http://localhost:3000");

    @Test
    void entryPointWrites401ContractJson() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/dashboard/summary");
        MockHttpServletResponse response = new MockHttpServletResponse();

        SecurityConfig.writeAuthEntryPoint(request, response, objectMapper);

        assertEquals(401, response.getStatus());
        assertTrue(response.getContentType().startsWith("application/json"),
                "必须为 JSON（含 UTF-8 字符集），实际: " + response.getContentType());
        JsonNode body = objectMapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertEquals(10105, body.get("code").asInt(), "未登录应返回契约 10105");
        assertEquals("未登录或令牌缺失", body.get("message").asText());
    }

    @Test
    void entryPointBodyIsNotEmpty() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        SecurityConfig.writeAuthEntryPoint(new MockHttpServletRequest(), response, objectMapper);

        assertTrue(response.getContentAsString(StandardCharsets.UTF_8).length() > 0,
                "响应体不得为空（空体会让前端解析失败且无法识别认证失效）");
    }
}