package com.nexus.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 登出令牌黑名单（P0-2 认证闭环）：登出后 token 立即失效，不再等到 JWT 自然过期。
 *
 * 双层存储语义：
 * - Redis 优先（键 nexus:auth:logout:&lt;token&gt;，TTL = token 剩余有效期），供多实例共享；
 * - 内存 Map 兜底（token → 过期时间戳）：本地 profile 无 Redis 或 Redis 抖动时保证登出语义一致。
 *   为什么在查询侧惰性判断过期而不是依赖定时清理：黑名单规模 = 登出次数，演示与联调量级下
 *   惰性清理足够；写入新条目时顺带清扫一次已过期项，避免长会话下无界增长。
 *
 * 为什么存过期时间戳：过滤器只在 token 解析成功（签名有效且未过期）后才查黑名单，
 * 因此命中即拒绝；Redis 残留 key 的 TTL 与 token 剩余有效期一致，不会误伤新 token。
 */
@Component
public class TokenBlacklist {

    private static final Logger log = LoggerFactory.getLogger(TokenBlacklist.class);

    private static final String KEY_PREFIX = "nexus:auth:logout:";

    private final StringRedisTemplate redisTemplate;
    /** 内存兜底：token → 过期时间戳（epoch 毫秒） */
    private final Map<String, Long> memoryBlacklist = new ConcurrentHashMap<>();

    public TokenBlacklist(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /** 登出时写入：Redis 优先，失败静默降级内存（登出属低风险操作，不阻断） */
    public void add(String token, Duration ttl) {
        long expireAt = System.currentTimeMillis() + Math.max(1, ttl.toMillis());
        sweepExpired();
        memoryBlacklist.put(token, expireAt);
        try {
            redisTemplate.opsForValue().set(KEY_PREFIX + token, "1", ttl);
        } catch (Exception e) {
            log.warn("登出黑名单 Redis 写入降级（内存兜底生效）: {}", e.getMessage());
        }
    }

    /** 过滤器逐请求调用：Redis 命中或内存命中均视为已登出 */
    public boolean isBlacklisted(String token) {
        Long expireAt = memoryBlacklist.get(token);
        if (expireAt != null) {
            if (expireAt > System.currentTimeMillis()) {
                return true;
            }
            memoryBlacklist.remove(token);
        }
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(KEY_PREFIX + token));
        } catch (Exception e) {
            log.warn("登出黑名单 Redis 查询降级（仅内存判定）: {}", e.getMessage());
            return false;
        }
    }

    private void sweepExpired() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, Long>> it = memoryBlacklist.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue() <= now) {
                it.remove();
            }
        }
    }
}