package com.nexus.common.cache;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程内短 TTL 缓存（P1-1 简报缓存）。
 * local profile 无 Redis 实跑能力，用内存缓存实现同样的 30 分钟口径；
 * 云端 D10 收口时可在同接口下替换为 Redis 实现，调用方无感。
 * 线程安全：所有读写经 synchronized（简报重建为低频操作，无热点竞争）。
 */
@Component
public class TtlCache<V> {

    private record Entry<V>(V value, Instant expiresAt) {
    }

    private final ConcurrentHashMap<String, Entry<V>> store = new ConcurrentHashMap<>();
    private final Duration ttl;

    public TtlCache() {
        this(Duration.ofMinutes(30));
    }

    public TtlCache(Duration ttl) {
        this.ttl = ttl;
    }

    public synchronized V get(String key) {
        Entry<V> entry = store.get(key);
        if (entry == null) {
            return null;
        }
        if (entry.expiresAt().isBefore(Instant.now())) {
            store.remove(key);
            return null;
        }
        return entry.value();
    }

    public synchronized void put(String key, V value) {
        store.put(key, new Entry<>(value, Instant.now().plus(ttl)));
    }

    public synchronized void evict(String key) {
        store.remove(key);
    }
}