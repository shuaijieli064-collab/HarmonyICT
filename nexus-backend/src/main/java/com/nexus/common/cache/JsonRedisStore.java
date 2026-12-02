package com.nexus.common.cache;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * JSON 字符串 Redis 存储封装（D10 收口：规则配置/简报缓存跨实例共享）。
 * 弱依赖降级：Redis 不可用（本地未启动/云上抖动）时静默降级——get 返回 null 触发调用方
 * 直算/走内存缓存，put 忽略；不抛异常，保证主流程（风险扫描/简报）永不因 Redis 中断。
 * 序列化由调用方负责（各自类型明确，避免泛型容器反序列化的类型擦除问题）。
 */
@Component
public class JsonRedisStore {

    private static final Logger log = LoggerFactory.getLogger(JsonRedisStore.class);

    private final StringRedisTemplate redisTemplate;

    public JsonRedisStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /** 读取缓存值；Redis 不可用或键不存在返回 null（调用方降级重算） */
    public String get(String key) {
        try {
            return redisTemplate.opsForValue().get(key);
        } catch (RuntimeException e) {
            log.debug("Redis 读取失败，降级本地缓存/直算: key={}, reason={}", key, e.getMessage());
            return null;
        }
    }

    /** 写入缓存值（带 TTL）；Redis 不可用时忽略（内存缓存仍生效） */
    public void put(String key, String value, Duration ttl) {
        try {
            redisTemplate.opsForValue().set(key, value, ttl);
        } catch (RuntimeException e) {
            log.debug("Redis 写入失败，忽略: key={}, reason={}", key, e.getMessage());
        }
    }

    /** 失效缓存；Redis 不可用时忽略 */
    public void evict(String key) {
        try {
            redisTemplate.delete(key);
        } catch (RuntimeException e) {
            log.debug("Redis 失效失败，忽略: key={}, reason={}", key, e.getMessage());
        }
    }
}