package com.nexus.ingestion.pipeline;

import com.nexus.ai.dto.ExtractionRequest;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Collections;

/**
 * 待确认抽取结果缓存（12-14 增补契约 6.1，审查问题 #1）。
 * 抽取完成后结果暂存此处，来源进入 pending_review；用户确认后由编排服务消费并落库。
 * 单实例内存缓存：LRU 上限淘汰，容量内预览/确认共用同一次抽取结果（避免 LLM 重抽导致
 * 预览与落库内容不一致）；缓存被淘汰或重启丢失时，预览/确认端点自动重抽兜底。
 * 红线：按 userId 隔离，get/remove 必须带 userId 校验。
 */
@Component
public class PendingExtractionStore {

    /** 缓存上限：超过后淘汰最久未访问的来源（单实例演示规模足够） */
    private static final int MAX_ENTRIES = 128;

    /** 待确认条目：抽取结果 + 告警 */
    public record PendingEntry(Long userId, ExtractionRequest.ExtractionResult result, List<String> warnings) {
    }

    private final Map<Long, PendingEntry> cache = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, PendingEntry> eldest) {
                    return size() > MAX_ENTRIES;
                }
            });

    public void put(Long sourceId, PendingEntry entry) {
        cache.put(sourceId, entry);
    }

    /** 按 userId 校验归属；不存在/不属于该用户返回 null */
    public PendingEntry get(Long userId, Long sourceId) {
        PendingEntry entry = cache.get(sourceId);
        return entry != null && entry.userId().equals(userId) ? entry : null;
    }

    /** 按 userId 校验归属后移除；返回被移除的条目（不存在/不属于该用户返回 null） */
    public PendingEntry remove(Long userId, Long sourceId) {
        PendingEntry entry = cache.remove(sourceId);
        return entry != null && entry.userId().equals(userId) ? entry : null;
    }
}
