package com.nexus.ask.retrieval;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.nexus.ai.ask.QueryKeywords;
import com.nexus.ai.dto.EvidenceItem;
import com.nexus.world.entity.WorldEntity;
import com.nexus.world.entity.WorldEvent;
import com.nexus.world.entity.WorldFact;
import com.nexus.world.entity.WorldSource;
import com.nexus.world.mapper.SourceChunkMapper;
import com.nexus.world.mapper.WorldEntityMapper;
import com.nexus.world.mapper.WorldEventMapper;
import com.nexus.world.mapper.WorldFactMapper;
import com.nexus.world.mapper.WorldSourceMapper;

/**
 * Ask NEXUS 检索召回（最终版冲刺 A-4）。只负责「按 user_id 召回候选」，排序交给 B 的 {@code EvidenceReranker}。
 *
 * 召回策略（不依赖中文分词插件）：
 * 1. 实体名包含匹配：用户实体名出现在问题里 → 该实体名下的事实与事件全部召回（最强信号）；
 * 2. 关键词召回：{@link QueryKeywords} 给出的关键词（含「保修→warranty」这类谓词同义词）对
 *    world_facts(active) / world_events / source_chunks 做 ILIKE 等价匹配（UPPER(...) LIKE UPPER(...)，H2/PG 通用）。
 * 红线：所有查询必须带 user_id；world_facts 只取 active。
 */
@Component
public class EvidenceRetriever {

    private static final int ENTITY_LIMIT = 500;
    private static final int FACT_LIMIT = 60;
    private static final int EVENT_LIMIT = 30;
    private static final int CHUNK_LIMIT = 20;
    private static final int MAX_CANDIDATES = 100;
    private static final int EVIDENCE_CHARS = 300;
    /** 事件/分片只用「强关键词」（权重 ≥ 1.0）召回，短文本上滑窗碎片噪音大 */
    private static final double STRONG_KEYWORD_WEIGHT = 1.0;

    private static final List<String> FACT_COLUMNS = List.of("object_value", "normalized_value", "predicate", "evidence");
    private static final List<String> EVENT_COLUMNS = List.of("title", "description");
    private static final List<String> CHUNK_COLUMNS = List.of("content");

    private final WorldEntityMapper entityMapper;
    private final WorldFactMapper factMapper;
    private final WorldEventMapper eventMapper;
    private final SourceChunkMapper chunkMapper;
    private final WorldSourceMapper sourceMapper;

    public EvidenceRetriever(WorldEntityMapper entityMapper, WorldFactMapper factMapper,
                             WorldEventMapper eventMapper, SourceChunkMapper chunkMapper,
                             WorldSourceMapper sourceMapper) {
        this.entityMapper = entityMapper;
        this.factMapper = factMapper;
        this.eventMapper = eventMapper;
        this.chunkMapper = chunkMapper;
        this.sourceMapper = sourceMapper;
    }

    public List<EvidenceItem> retrieve(Long userId, String rawQuestion) {
        String question = QueryKeywords.normalize(rawQuestion);
        QueryKeywords.Query query = QueryKeywords.analyze(rawQuestion);
        List<QueryKeywords.Keyword> keywords = query.keywords();
        if (keywords.isEmpty()) {
            return List.of();
        }
        List<QueryKeywords.Keyword> strong = query.strong(STRONG_KEYWORD_WEIGHT);

        // 1. 实体名包含匹配
        Map<Long, String> entityNames = new HashMap<>();
        List<Long> matchedEntityIds = new ArrayList<>();
        for (WorldEntity entity : entityMapper.selectList(new LambdaQueryWrapper<WorldEntity>()
                .eq(WorldEntity::getUserId, userId)
                .eq(WorldEntity::getStatus, 1)
                .last("LIMIT " + ENTITY_LIMIT))) {
            String normalName = QueryKeywords.normalize(entity.getName());
            if (normalName.length() < 2) {
                continue;
            }
            entityNames.put(entity.getId(), entity.getName());
            if (question.contains(normalName)) {
                matchedEntityIds.add(entity.getId());
            }
        }

        // 2. 事实：实体下全部 + 关键词命中
        Map<Long, WorldFact> facts = new LinkedHashMap<>();
        if (!matchedEntityIds.isEmpty()) {
            for (WorldFact fact : factMapper.selectList(new LambdaQueryWrapper<WorldFact>()
                    .eq(WorldFact::getUserId, userId)
                    .eq(WorldFact::getStatus, "active")
                    .in(WorldFact::getSubjectId, matchedEntityIds)
                    .orderByDesc(WorldFact::getUpdatedAt)
                    .last("LIMIT " + FACT_LIMIT))) {
                facts.putIfAbsent(fact.getId(), fact);
            }
        }
        if (!keywords.isEmpty()) {
            for (WorldFact fact : factMapper.selectList(new LambdaQueryWrapper<WorldFact>()
                    .eq(WorldFact::getUserId, userId)
                    .eq(WorldFact::getStatus, "active")
                    .and(w -> likeAny(w, keywords, FACT_COLUMNS))
                    .orderByDesc(WorldFact::getConfidence)
                    .last("LIMIT " + FACT_LIMIT))) {
                facts.putIfAbsent(fact.getId(), fact);
            }
        }

        // 3. 事件：匹配实体的事件 + 强关键词命中
        Map<Long, WorldEvent> events = new LinkedHashMap<>();
        if (!matchedEntityIds.isEmpty()) {
            for (WorldEvent event : eventMapper.selectList(new LambdaQueryWrapper<WorldEvent>()
                    .eq(WorldEvent::getUserId, userId)
                    .in(WorldEvent::getEntityId, matchedEntityIds)
                    .orderByDesc(WorldEvent::getOccurredAt)
                    .last("LIMIT " + EVENT_LIMIT))) {
                events.putIfAbsent(event.getId(), event);
            }
        }
        if (!strong.isEmpty()) {
            for (WorldEvent event : eventMapper.selectList(new LambdaQueryWrapper<WorldEvent>()
                    .eq(WorldEvent::getUserId, userId)
                    .and(w -> likeAny(w, strong, EVENT_COLUMNS))
                    .orderByDesc(WorldEvent::getOccurredAt)
                    .last("LIMIT " + EVENT_LIMIT))) {
                events.putIfAbsent(event.getId(), event);
            }
        }

        // 4. 原文分片：强关键词命中
        Map<Long, com.nexus.world.entity.SourceChunk> chunks = new LinkedHashMap<>();
        if (!strong.isEmpty()) {
            for (com.nexus.world.entity.SourceChunk chunk : chunkMapper.selectList(new LambdaQueryWrapper<com.nexus.world.entity.SourceChunk>()
                    .eq(com.nexus.world.entity.SourceChunk::getUserId, userId)
                    .and(w -> likeAny(w, strong, CHUNK_COLUMNS))
                    .orderByDesc(com.nexus.world.entity.SourceChunk::getSourceId)
                    .last("LIMIT " + CHUNK_LIMIT))) {
                chunks.putIfAbsent(chunk.getId(), chunk);
            }
        }

        return buildItems(userId, matchedEntityIds, entityNames, facts, events, chunks);
    }

    /** 拼出 (col LIKE kw1 OR col LIKE kw2 ...) 的 OR 组；关键词已归一化且走参数绑定，无拼接注入面 */
    private static void likeAny(LambdaQueryWrapper<?> wrapper, List<QueryKeywords.Keyword> keywords,
                                List<String> columns) {
        boolean first = true;
        for (QueryKeywords.Keyword keyword : keywords) {
            String like = "%" + keyword.term() + "%";
            for (String column : columns) {
                if (!first) {
                    wrapper.or();
                }
                first = false;
                // PostgreSQL 的 ILIKE 等价写法：UPPER() LIKE UPPER()，H2 PostgreSQL 模式同样支持
                wrapper.apply("UPPER(" + column + ") LIKE UPPER({0})", like);
            }
        }
    }

    private List<EvidenceItem> buildItems(Long userId, List<Long> matchedEntityIds, Map<Long, String> entityNames,
                                          Map<Long, WorldFact> facts, Map<Long, WorldEvent> events,
                                          Map<Long, com.nexus.world.entity.SourceChunk> chunks) {
        Set<Long> sourceIds = new LinkedHashSet<>();
        facts.values().forEach(f -> addId(sourceIds, f.getSourceId()));
        events.values().forEach(e -> addId(sourceIds, e.getSourceId()));
        chunks.values().forEach(c -> addId(sourceIds, c.getSourceId()));
        Map<Long, String> sourceNames = loadSourceNames(userId, sourceIds);

        List<EvidenceItem> items = new ArrayList<>();
        for (WorldFact fact : facts.values()) {
            String unit = fact.getUnit() == null || fact.getUnit().isBlank() ? "" : " " + fact.getUnit();
            items.add(new EvidenceItem(EvidenceItem.TYPE_FACT, fact.getId(), fact.getSourceId(),
                    sourceNames.get(fact.getSourceId()), entityNames.get(fact.getSubjectId()),
                    fact.getPredicate(), fact.getPredicate() + "=" + fact.getObjectValue() + unit,
                    truncate(fact.getEvidence()), null,
                    fact.getConfidence() == null ? null : fact.getConfidence().doubleValue(), null,
                    matchedEntityIds.contains(fact.getSubjectId())));
        }
        for (WorldEvent event : events.values()) {
            items.add(new EvidenceItem(EvidenceItem.TYPE_EVENT, event.getId(), event.getSourceId(),
                    sourceNames.get(event.getSourceId()), entityNames.get(event.getEntityId()),
                    event.getEventType(), event.getTitle(), truncate(event.getDescription()),
                    event.getOccurredAt(), null, null, matchedEntityIds.contains(event.getEntityId())));
        }
        for (com.nexus.world.entity.SourceChunk chunk : chunks.values()) {
            items.add(new EvidenceItem(EvidenceItem.TYPE_CHUNK, chunk.getId(), chunk.getSourceId(),
                    sourceNames.get(chunk.getSourceId()), null, null,
                    truncate(chunk.getContent(), 200), truncate(chunk.getContent(), 600),
                    null, null, chunk.getPage(), false));
        }
        return items.size() > MAX_CANDIDATES ? List.copyOf(items.subList(0, MAX_CANDIDATES)) : items;
    }

    private Map<Long, String> loadSourceNames(Long userId, Set<Long> sourceIds) {
        Map<Long, String> names = new HashMap<>();
        if (sourceIds.isEmpty()) {
            return names;
        }
        for (WorldSource source : sourceMapper.selectBatchIds(sourceIds)) {
            // 防御性复核：即使 id 来自本用户记录，也只回填属于该用户的来源名
            if (userId.equals(source.getUserId())) {
                names.put(source.getId(), source.getFileName());
            }
        }
        return names;
    }

    private static void addId(Set<Long> ids, Long id) {
        if (id != null) {
            ids.add(id);
        }
    }

    private static String truncate(String text) {
        return truncate(text, EVIDENCE_CHARS);
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        String value = text.strip();
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }
}
