package com.nexus.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;


import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * P0-2 登出黑名单：Redis 优先 + 内存兜底（本地无 Redis 语义一致），TTL 过期自动失效。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TokenBlacklistTest {

    private static final String KEY_PREFIX = "nexus:auth:logout:";

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ValueOperations<String, String> valueOps;

    private TokenBlacklist blacklist;

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        blacklist = new TokenBlacklist(redisTemplate);
    }

    @Test
    void addWritesRedisKeyWithTtl() {
        blacklist.add("tok-1", Duration.ofMinutes(5));

        verify(valueOps).set(eq(KEY_PREFIX + "tok-1"), eq("1"), eq(Duration.ofMinutes(5)));
        assertTrue(blacklist.isBlacklisted("tok-1"), "写入后（内存兜底）应立即命中");
    }

    @Test
    void redisFailureFallsBackToMemory() {
        doThrow(new RuntimeException("connection refused")).when(valueOps)
                .set(any(String.class), any(String.class), any(Duration.class));

        blacklist.add("tok-2", Duration.ofMinutes(5));

        assertTrue(blacklist.isBlacklisted("tok-2"), "Redis 不可用时内存兜底必须命中（本地登出语义一致）");
    }

    @Test
    void redisQueryFailureStillChecksMemory() {
        when(redisTemplate.hasKey(any(String.class))).thenThrow(new RuntimeException("timeout"));
        blacklist.add("tok-3", Duration.ofMinutes(5));

        assertTrue(blacklist.isBlacklisted("tok-3"));
        assertFalse(blacklist.isBlacklisted("never-added"), "未登出的 token 不受影响");
    }

    @Test
    void memoryEntryExpiresAfterTtl() throws InterruptedException {
        blacklist.add("tok-4", Duration.ofMillis(120));

        // 有界轮询等待 TTL 过期（避免引入 awaitility 依赖），上限 2 秒
        long deadline = System.currentTimeMillis() + 2000;
        while (blacklist.isBlacklisted("tok-4") && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }

        assertFalse(blacklist.isBlacklisted("tok-4"), "TTL 过期后不应再命中");
    }

    @Test
    void unknownTokenNotBlacklisted() {
        when(redisTemplate.hasKey(KEY_PREFIX + "tok-5")).thenReturn(false);

        assertFalse(blacklist.isBlacklisted("tok-5"));
    }

    @Test
    void redisHitReturnsTrue() {
        when(redisTemplate.hasKey(KEY_PREFIX + "tok-6")).thenReturn(true);

        assertTrue(blacklist.isBlacklisted("tok-6"));
    }
}