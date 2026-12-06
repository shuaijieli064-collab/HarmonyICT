package com.nexus.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.MalformedJwtException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * P0-2 认证闭环：登出后 token 命中黑名单 → 401 + code=10103，且业务链不再执行；
 * 未登出/无效 token 行为不变（无效 token 由授权层统一 401）。
 */
class JwtAuthenticationFilterBlacklistTest {

    private final JwtTokenProvider tokenProvider = mock(JwtTokenProvider.class);
    private final TokenBlacklist blacklist = mock(TokenBlacklist.class);
    // findAndRegisterModules：Result.timestamp 为 Instant，需 JSR310 模块（与 Boot 容器内 ObjectMapper 行为一致）
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final JwtAuthenticationFilter filter =
            new JwtAuthenticationFilter(tokenProvider, blacklist, objectMapper);

    private MockHttpServletRequest request;
    private MockHttpServletResponse response;
    private MockFilterChain chain;

    @BeforeEach
    void setUp() {
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
        chain = new MockFilterChain();
    }

    @AfterEach
    void clearSecurityContext() {
        // 过滤器认证成功路径会向当前线程（surefire main，全量跑时被所有测试类复用）写入
        // SecurityContext，测试结束必须清理，否则后续 @SpringBootTest 的无 token 请求
        // 会被残留认证放行，落进业务层 UserContext 缺失的 500
        SecurityContextHolder.clearContext();
    }

    private Claims claimsOfUser(String userId) {
        Claims claims = mock(Claims.class);
        when(claims.getSubject()).thenReturn(userId);
        return claims;
    }

    @Test
    void blacklistedTokenGets401With10103AndSkipsChain() throws Exception {
        request.addHeader("Authorization", "Bearer logged-out-token");
        Claims claims = claimsOfUser("42");
        when(tokenProvider.parse("logged-out-token")).thenReturn(claims);
        when(blacklist.isBlacklisted("logged-out-token")).thenReturn(true);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        assertTrue(response.getContentType().startsWith("application/json"),
                "应返回 JSON（含 UTF-8 字符集），实际: " + response.getContentType());
        JsonNode body = objectMapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertEquals(10103, body.get("code").asInt(), "登出后旧 token 应返回契约码 10103");
        assertNull(chain.getRequest(), "命中黑名单后不应继续执行业务链");
    }

    @Test
    void validTokenPassesThroughChain() throws Exception {
        request.addHeader("Authorization", "Bearer valid-token");
        Claims claims = claimsOfUser("42");
        when(tokenProvider.parse("valid-token")).thenReturn(claims);
        when(blacklist.isBlacklisted("valid-token")).thenReturn(false);

        filter.doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        assertEquals(request, chain.getRequest(), "未登出的 token 不受影响，链路正常执行");
    }

    @Test
    void invalidTokenSkipsAuthButContinuesChain() throws Exception {
        request.addHeader("Authorization", "Bearer broken-token");
        when(tokenProvider.parse("broken-token")).thenThrow(new MalformedJwtException("bad token"));

        filter.doFilter(request, response, chain);

        assertEquals(200, response.getStatus(), "无效 token 由授权规则统一返回 401，过滤器不写响应");
        assertEquals(request, chain.getRequest(), "无效 token 不中断链路");
    }

    @Test
    void missingAuthorizationHeaderContinuesChain() throws Exception {
        filter.doFilter(request, response, chain);

        assertEquals(request, chain.getRequest());
        assertTrue(response.getContentAsString().isEmpty());
    }
}