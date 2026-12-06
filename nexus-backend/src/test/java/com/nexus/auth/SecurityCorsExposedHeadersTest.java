package com.nexus.auth;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P0-3 CORS 必须暴露 X-Nexus-Ask-Degraded：跨域场景下前端 JS 才能读到 Ask 降级标记头。
 */
class SecurityCorsExposedHeadersTest {

    private static final String DEGRADED_HEADER = "X-Nexus-Ask-Degraded";

    @Test
    void exposedHeadersContainAskDegradedMarker() {
        SecurityConfig config = new SecurityConfig("http://localhost:3000,http://localhost:3001");

        CorsConfigurationSource source = config.corsConfigurationSource();
        CorsConfiguration cors = source.getCorsConfiguration(new MockHttpServletRequest());

        assertNotNull(cors, "根路径应返回 CORS 配置");
        assertNotNull(cors.getExposedHeaders(), "exposedHeaders 不应为空");
        assertTrue(cors.getExposedHeaders().contains(DEGRADED_HEADER),
                "必须暴露 " + DEGRADED_HEADER + "，否则前端降级提示链路断裂");
    }

    @Test
    void allowedOriginsParseTrimsAndSkipsBlanks() {
        SecurityConfig config = new SecurityConfig(" http://localhost:3000 , ,http://localhost:3001");

        CorsConfiguration cors = config.corsConfigurationSource()
                .getCorsConfiguration(new MockHttpServletRequest());

        assertEquals(List.of("http://localhost:3000", "http://localhost:3001"), cors.getAllowedOrigins());
    }
}