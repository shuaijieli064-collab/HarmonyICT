package com.nexus.ingestion.pipeline;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.ai.ExtractionProvider;
import com.nexus.ai.dto.ExtractionRequest;
import com.nexus.ai.dto.OcrRequest;
import com.nexus.common.exception.BizException;
import com.nexus.common.result.ResultCode;
import com.nexus.ingestion.dto.ExtractionConfirmResponse;
import com.nexus.ingestion.dto.ExtractionPreviewResponse;
import com.nexus.ingestion.storage.StorageProvider;
import com.nexus.notification.entity.Notification;
import com.nexus.notification.mapper.NotificationMapper;
import com.nexus.world.dto.EventCreateRequest;
import com.nexus.world.dto.FactCreateRequest;
import com.nexus.world.entity.SourceChunk;
import com.nexus.world.entity.WorldEvent;
import com.nexus.world.entity.WorldSource;
import com.nexus.world.mapper.SourceChunkMapper;
import com.nexus.world.mapper.WorldEventMapper;
import com.nexus.world.mapper.WorldSourceMapper;
import com.nexus.world.service.WorldEntityService;
import com.nexus.world.service.WorldEventService;
import com.nexus.world.service.WorldFactService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 抽取入库编排服务（阶段四端到端联调核心链路）。
 * 上传成功后异步执行：文本提取（直读/OCR）→ AI 抽取（B 的 ExtractionProvider）→
 * 结果暂存待确认（pending_review）→ 用户确认后实体 find-or-create（归一化幂等）→
 * 事实与事件落库 → 状态机回写。
 *
 * 状态机（契约 4.2 + 12-14 增补契约 6.1，供 C 轮询）：
 * pending → parsing → pending_review（有抽取内容/告警，等待确认入库）
 *                    → parsed（确认 confirm / 丢弃 discard / 抽取为空且无告警）
 *                    / failed。
 * 原文分片（最终版冲刺 A-2）：文本提取后先删后插写 source_chunks，供 Ask NEXUS 检索引用原文；
 * 分片失败只记日志，不影响事实抽取主链路。
 * 幂等：已 parsing/parsed 的来源跳过重复触发；事实重抽由 P1-5 唯一键 + 服务层链式失效兜底；
 * 事件按 (user_id, source_id, event_type, occurred_at, title) 应用层查重
 * （2026-11-23 与 B 契约 f60bb4d 第 6 节对齐，不加 DDL）。
 * 红线：user_id 由服务端注入，禁止取自抽取结果；抽取失败不抛出到调用方（异步吞异常记日志）；
 * 预览/确认按 user_id 严格隔离。
 */
@Component
public class ExtractionPipelineService {

    private static final Logger log = LoggerFactory.getLogger(ExtractionPipelineService.class);

    /** 抽取目标提示（契约 4.2 建议），覆盖发票/订阅/保修/学习计划场景 */
    private static final List<String> SCHEMA_HINTS =
            List.of("assets", "subscriptions", "warranties", "income", "goals", "courses");

    private static final Map<String, String> ENTITY_TYPE_MAPPING = Map.of(
            "device", "asset",
            "subscription", "asset",
            "account", "asset",
            "asset", "asset",
            "organization", "org",
            "person", "person");

    private final WorldSourceMapper sourceMapper;
    private final WorldEventMapper eventMapper;
    private final SourceChunkMapper chunkMapper;
    private final StorageProvider storageProvider;
    private final SourceTextExtractor textExtractor;
    private final ExtractionProvider extractionProvider;
    private final WorldEntityService entityService;
    private final WorldFactService factService;
    private final WorldEventService eventService;
    private final ObjectMapper objectMapper;
    private final NotificationMapper notificationMapper;
    private final PendingExtractionStore pendingStore;

    public ExtractionPipelineService(WorldSourceMapper sourceMapper, WorldEventMapper eventMapper,
                                     SourceChunkMapper chunkMapper,
                                     StorageProvider storageProvider, SourceTextExtractor textExtractor,
                                     ExtractionProvider extractionProvider, WorldEntityService entityService,
                                     WorldFactService factService, WorldEventService eventService,
                                     ObjectMapper objectMapper, NotificationMapper notificationMapper,
                                     PendingExtractionStore pendingStore) {
        this.sourceMapper = sourceMapper;
        this.eventMapper = eventMapper;
        this.chunkMapper = chunkMapper;
        this.storageProvider = storageProvider;
        this.textExtractor = textExtractor;
        this.extractionProvider = extractionProvider;
        this.entityService = entityService;
        this.factService = factService;
        this.eventService = eventService;
        this.objectMapper = objectMapper;
        this.notificationMapper = notificationMapper;
        this.pendingStore = pendingStore;
    }

    /**
     * 异步执行抽取链路。由上传服务在落库后调用（跨 Bean 调用走 @Async 代理）。
     * 抽取完成后不直接落库：有内容或告警 → 暂存待确认并置 pending_review；全空 → 直接 parsed。
     */
    @Async
    public void processAsync(Long userId, Long sourceId) {
        WorldSource source = sourceMapper.selectById(sourceId);
        if (source == null || !source.getUserId().equals(userId)) {
            log.warn("抽取编排跳过：来源不存在或不属于当前用户 sourceId={} userId={}", sourceId, userId);
            return;
        }
        if (!"pending".equals(source.getStatus())) {
            log.info("抽取编排跳过：来源状态 {} 非 pending sourceId={}", source.getStatus(), sourceId);
            return;
        }
        // P2-9：状态推进改条件更新（pending 闸门）——并发触发同一来源时抢不到即跳过，不重复抽取
        if (!markStatus(source, "parsing", "pending")) {
            log.info("抽取编排跳过：状态已被并发推进 sourceId={} userId={}", sourceId, userId);
            return;
        }
        try {
            ExtractionRequest.ExtractionResult result = runExtraction(userId, source);
            List<String> warnings = result.warnings() == null ? List.of() : result.warnings();
            boolean hasContent = !result.facts().isEmpty() || !result.events().isEmpty();
            if (hasContent || !warnings.isEmpty()) {
                pendingStore.put(source.getId(), new PendingExtractionStore.PendingEntry(userId, result, warnings));
                markStatus(source, "pending_review", "parsing");
                notifyPendingReview(source, result.facts().size(), result.events().size());
                log.info("抽取编排完成，等待确认入库 sourceId={} userId={} facts={} events={} warnings={}",
                        sourceId, userId, result.facts().size(), result.events().size(), warnings.size());
            } else {
                markStatus(source, "parsed", "parsing");
                log.info("抽取编排完成（无内容） sourceId={} userId={}", sourceId, userId);
            }
        } catch (Exception e) {
            log.error("抽取编排失败 sourceId={} userId={}", sourceId, userId, e);
            markStatus(source, "failed", "parsing");
            recordExtractionFailure(source, e);
        }
    }

    /** 抽取（不含落库）：文本提取 → 分片 → AI 抽取。供异步编排与预览/确认缓存失效重抽共用。 */
    private ExtractionRequest.ExtractionResult runExtraction(Long userId, WorldSource source) {
        String extension = extensionOf(source.getFileName());
        byte[] content = storageProvider.load(userId, source.getObsKey());
        SourceTextExtractor.ExtractedText text = textExtractor.extract(extension, content);
        if (text.maxPage() > 0) {
            source.setPageCount(text.maxPage());
            // P2-9：markStatus 改为只更新状态字段后，page_count 单独落库（条件按 id，无并发风险）
            sourceMapper.update(null, new LambdaUpdateWrapper<WorldSource>()
                    .eq(WorldSource::getId, source.getId())
                    .set(WorldSource::getPageCount, text.maxPage()));
        }
        writeChunks(userId, source.getId(), text);

        return extractionProvider.extract(
                new ExtractionRequest(source.getId().toString(), text.fullText(), SCHEMA_HINTS));
    }

    /**
     * 抽取预览（契约 6.1 GET /sources/{id}/extraction-preview）。
     * 仅 pending_review 来源可调；优先取暂存结果，缓存失效（重启/淘汰）时自动重抽兜底。
     */
    public ExtractionPreviewResponse preview(Long userId, Long sourceId) {
        WorldSource source = requireReviewSource(userId, sourceId);
        PendingExtractionStore.PendingEntry entry = pendingStore.get(userId, sourceId);
        if (entry == null) {
            log.info("待确认缓存失效，重抽兜底 sourceId={} userId={}", sourceId, userId);
            entry = reExtract(userId, source);
        }
        ExtractionRequest.ExtractionResult result = entry.result();
        List<ExtractionPreviewResponse.PreviewFact> facts = result.facts().stream()
                .map(fact -> new ExtractionPreviewResponse.PreviewFact(
                        firstNonBlank(strOf(fact.extra() == null ? Map.of() : fact.extra(),
                                "entity_type", "entityType"), fact.subjectType()),
                        fact.subjectName(), fact.predicate(), fact.objectValue(), fact.confidence()))
                .toList();
        List<ExtractionPreviewResponse.PreviewEvent> events = result.events().stream()
                .map(event -> {
                    Instant occurredAt = firstInstant(event.startAt(), event.dueAt(), event.endAt());
                    return new ExtractionPreviewResponse.PreviewEvent(event.eventType(), event.title(),
                            occurredAt == null ? null : occurredAt.toString(), event.confidence());
                })
                .toList();
        return new ExtractionPreviewResponse(source.getId(), source.getFileName(), source.getStatus(),
                facts.size(), events.size(), facts, events, entry.warnings());
    }

    /**
     * 抽取确认/丢弃（契约 6.1 POST /sources/{id}/confirm-extraction）。
     * confirm：按暂存结果落库实体/事实/事件后置 parsed；discard：不落库直接置 parsed（分片保留）。
     */
    public ExtractionConfirmResponse confirm(Long userId, Long sourceId, String action) {
        WorldSource source = requireReviewSource(userId, sourceId);
        PendingExtractionStore.PendingEntry entry = pendingStore.get(userId, sourceId);
        if (entry == null) {
            log.info("待确认缓存失效，重抽兜底 sourceId={} userId={}", sourceId, userId);
            entry = reExtract(userId, source);
        }
        int factsCreated = 0;
        int eventsCreated = 0;
        if ("confirm".equals(action)) {
            factsCreated = persistFacts(userId, source.getId(), entry.result());
            eventsCreated = persistEvents(userId, source.getId(), entry.result());
        }
        markStatus(source, "parsed", "pending_review");
        pendingStore.remove(userId, sourceId);
        log.info("抽取确认完成 sourceId={} userId={} action={} facts={} events={}",
                sourceId, userId, action, factsCreated, eventsCreated);
        return new ExtractionConfirmResponse(sourceId, "parsed", factsCreated, eventsCreated, entry.warnings());
    }

    /** 事实落库（确认入库阶段），返回实际落库条数。 */
    private int persistFacts(Long userId, Long sourceId, ExtractionRequest.ExtractionResult result) {
        int created = 0;
        for (ExtractionRequest.ExtractedFact fact : result.facts()) {
            if (persistFact(userId, sourceId, fact) != null) {
                created++;
            }
        }
        return created;
    }

    /** 事件落库（确认入库阶段），返回实际落库条数。 */
    private int persistEvents(Long userId, Long sourceId, ExtractionRequest.ExtractionResult result) {
        int created = 0;
        for (ExtractionRequest.ExtractedEvent event : result.events()) {
            if (persistEvent(userId, sourceId, event, buildEntityIdMap(userId, sourceId, result))) {
                created++;
            }
        }
        return created;
    }

    /** 由事实重建临时实体 ID → 落库主键映射（事件关联用；确认阶段事实已落库，直接重算） */
    private Map<String, Long> buildEntityIdMap(Long userId, Long sourceId,
                                               ExtractionRequest.ExtractionResult result) {
        Map<String, Long> entityIds = new HashMap<>();
        for (ExtractionRequest.ExtractedFact fact : result.facts()) {
            Map<String, Object> extra = fact.extra() == null ? Map.of() : fact.extra();
            String tempEntityId = strOf(extra, "entity_id", "entityId");
            if (tempEntityId != null) {
                String schemaEntityType = firstNonBlank(
                        strOf(extra, "entity_type", "entityType"), fact.subjectType());
                Long existing = entityService.findOrCreateByNormalizedName(userId,
                        mapEntityType(schemaEntityType), fact.subjectName(), "{}");
                entityIds.putIfAbsent(tempEntityId, existing);
            }
        }
        return entityIds;
    }

    /**
     * 写入原文分片：先按 (user_id, source_id) 删除旧分片再插入，重抽幂等且不触碰其他用户数据。
     * 分片只服务问答引用，失败不改变来源状态、不阻断事实抽取。
     */
    void writeChunks(Long userId, Long sourceId, SourceTextExtractor.ExtractedText text) {
        try {
            List<SourceChunker.Chunk> chunks = SourceChunker.chunk(
                    text == null ? null : text.fullText(),
                    text == null ? null : text.blocks());
            chunkMapper.delete(new LambdaQueryWrapper<SourceChunk>()
                    .eq(SourceChunk::getUserId, userId)
                    .eq(SourceChunk::getSourceId, sourceId));
            Instant now = Instant.now();
            for (SourceChunker.Chunk chunk : chunks) {
                SourceChunk entity = new SourceChunk();
                entity.setUserId(userId);
                entity.setSourceId(sourceId);
                entity.setChunkIndex(chunk.index());
                entity.setPage(chunk.page());
                entity.setContent(chunk.content());
                entity.setCreatedAt(now);
                chunkMapper.insert(entity);
            }
            log.info("原文分片写入完成 sourceId={} userId={} chunks={}", sourceId, userId, chunks.size());
        } catch (Exception e) {
            log.warn("原文分片写入失败，不影响事实抽取 sourceId={} userId={} reason={}",
                    sourceId, userId, e.getMessage());
        }
    }

    private Long persistFact(Long userId, Long sourceId, ExtractionRequest.ExtractedFact fact) {
        Map<String, Object> extra = fact.extra() == null ? Map.of() : fact.extra();
        String schemaEntityType = firstNonBlank(
                strOf(extra, "entity_type", "entityType"), fact.subjectType());
        String entityType = mapEntityType(schemaEntityType);
        Long subjectId = entityService.findOrCreateByNormalizedName(userId, entityType, fact.subjectName(), "{}");

        factService.create(userId, new FactCreateRequest(
                subjectId,
                fact.predicate(),
                fact.objectValue(),
                strOf(extra, "value_type", "valueType"),
                strOf(extra, "unit", "unit"),
                strOf(extra, "normalized_value", "normalizedValue"),
                serializeEvidence(extra.get("evidence")),
                sourceId,
                parseDate(strOf(extra, "valid_from", "validFrom")),
                parseDate(strOf(extra, "valid_until", "validUntil")),
                BigDecimal.valueOf(fact.confidence()),
                strOf(extra, "fact_status", "factStatus")));
        return subjectId;
    }

    /**
     * 事件落库。按拍板口径：应用层查重、无 DDL；无时间字段跳过；单条失败隔离。
     * 返回是否实际落库（确认入库阶段用于计数）。
     */
    private boolean persistEvent(Long userId, Long sourceId, ExtractionRequest.ExtractedEvent event,
                                 Map<String, Long> entityIds) {
        try {
            Long eventSourceId = parseSourceId(event.sourceId(), sourceId);
            if (eventSourceId == null) {
                log.warn("事件跳过：source_id 非法 eventId={} sourceId={}", event.eventId(), event.sourceId());
                return false;
            }
            if (!eventSourceId.equals(sourceId)) {
                WorldSource eventSource = sourceMapper.selectById(eventSourceId);
                if (eventSource == null || !userId.equals(eventSource.getUserId())) {
                    log.warn("事件跳过：来源不属于当前用户 eventId={} sourceId={}", event.eventId(), eventSourceId);
                    return false;
                }
            }

            Instant occurredAt = firstInstant(event.startAt(), event.dueAt(), event.endAt());
            if (occurredAt == null) {
                log.warn("事件跳过：缺少可归一时间 eventId={}", event.eventId());
                return false;
            }
            Long entityId = resolveEntityId(event.relatedEntityRefs(), entityIds);
            String description = evidenceSnippet(event.evidence());
            if (description == null) {
                log.warn("事件跳过：缺少原文证据 eventId={}", event.eventId());
                return false;
            }

            Long duplicated = eventMapper.selectCount(new LambdaQueryWrapper<WorldEvent>()
                    .eq(WorldEvent::getUserId, userId)
                    .eq(WorldEvent::getSourceId, sourceId)
                    .eq(WorldEvent::getEventType, event.eventType())
                    .eq(WorldEvent::getTitle, event.title())
                    .eq(WorldEvent::getOccurredAt, occurredAt));
            if (duplicated != null && duplicated > 0) {
                log.info("事件跳过：同源同类型同标题同时间已存在 eventId={} title={}", event.eventId(), event.title());
                return false;
            }

            eventService.create(userId, new EventCreateRequest(
                    entityId, event.eventType(), event.title(), description, occurredAt, sourceId));
            return true;
        } catch (Exception e) {
            // 单条事件失败不得影响同批事实与后续事件，也不改变来源状态。
            log.warn("单条事件入库失败已跳过 eventId={} reason={}", event.eventId(), e.getMessage());
            return false;
        }
    }

    /** 预览/确认前置校验：来源存在、归属当前用户、状态为 pending_review（契约 6.1）。 */
    private WorldSource requireReviewSource(Long userId, Long sourceId) {
        WorldSource source = sourceMapper.selectById(sourceId);
        if (source == null || !source.getUserId().equals(userId)) {
            throw new BizException(ResultCode.RESOURCE_NOT_FOUND);
        }
        if (!"pending_review".equals(source.getStatus())) {
            throw new BizException(ResultCode.EXTRACTION_NOT_IN_REVIEW,
                    "来源不在待确认状态（当前：" + source.getStatus() + "）");
        }
        return source;
    }

    /** 待确认缓存失效时的重抽兜底：重跑抽取（分片幂等重写）并重新暂存。 */
    private PendingExtractionStore.PendingEntry reExtract(Long userId, WorldSource source) {
        ExtractionRequest.ExtractionResult result = runExtraction(userId, source);
        List<String> warnings = result.warnings() == null ? List.of() : result.warnings();
        PendingExtractionStore.PendingEntry entry =
                new PendingExtractionStore.PendingEntry(userId, result, warnings);
        pendingStore.put(source.getId(), entry);
        return entry;
    }

    /**
     * 进入待确认时写 system 通知（契约 6.1）：用户离开上传页后仍能从通知入口回到确认流程。
     * 通知幂等：同一来源只通知一次（(refType=source, refId=sourceId) 查重）。
     */
    private void notifyPendingReview(WorldSource source, int factsCount, int eventsCount) {
        try {
            Long exists = notificationMapper.selectCount(new LambdaQueryWrapper<Notification>()
                    .eq(Notification::getUserId, source.getUserId())
                    .eq(Notification::getRefType, "source")
                    .eq(Notification::getRefId, source.getId()));
            if (exists != null && exists > 0) {
                return;
            }
            Notification notification = new Notification();
            notification.setUserId(source.getUserId());
            notification.setCategory("system");
            notification.setTitle("资料抽取完成，待确认入库");
            notification.setContent("「" + source.getFileName() + "」抽取到 " + factsCount + " 条事实、"
                    + eventsCount + " 条事件，请到资料上传页确认入库后生效。");
            notification.setRefType("source");
            notification.setRefId(source.getId());
            notification.setCreatedAt(Instant.now());
            notificationMapper.insert(notification);
        } catch (Exception ex) {
            // 通知为旁路能力：失败不影响主状态机
            log.warn("待确认通知写入降级 sourceId={}: {}", source.getId(), ex.getMessage());
        }
    }

    private Long parseSourceId(String raw, Long fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** occurred_at 优先级：start_at > due_at > end_at（Parser 已归一为 UTC 字符串）。 */
    private Instant firstInstant(String... values) {
        for (String value : values) {
            if (value == null || value.isBlank()) {
                continue;
            }
            try {
                return Instant.parse(value);
            } catch (DateTimeParseException e) {
                log.warn("事件时间解析失败，尝试下一个候选: {}", value);
            }
        }
        return null;
    }

    /** 仅解析 ent_* 引用；fact_* 引用按拍板口径忽略。 */
    private Long resolveEntityId(List<String> refs, Map<String, Long> entityIds) {
        if (refs == null) {
            return null;
        }
        for (String ref : refs) {
            if (ref != null && ref.startsWith("ent_")) {
                Long id = entityIds.get(ref);
                if (id != null) {
                    return id;
                }
            }
        }
        return null;
    }

    private String evidenceSnippet(Map<String, Object> evidence) {
        if (evidence == null) {
            return null;
        }
        Object raw = evidence.containsKey("text_snippet") ? evidence.get("text_snippet") : evidence.get("textSnippet");
        if (raw == null || raw.toString().isBlank()) {
            return null;
        }
        String snippet = raw.toString();
        return snippet.length() <= 200 ? snippet : snippet.substring(0, 200);
    }

    /** extraction-schema 10.6：device/subscription/account/asset → asset；organization → org；person → person；其余 → event */
    private String mapEntityType(String schemaEntityType) {
        if (schemaEntityType == null || schemaEntityType.isBlank()) {
            return "event";
        }
        return ENTITY_TYPE_MAPPING.getOrDefault(schemaEntityType.toLowerCase(Locale.ROOT), "event");
    }

    private String serializeEvidence(Object evidence) {
        if (evidence == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(evidence);
        } catch (Exception e) {
            log.warn("evidence 序列化失败，降级为 null: {}", e.getMessage());
            return null;
        }
    }

    /** YYYY-MM-DD → Instant（UTC 零点）；解析失败返回 null，不阻断链路 */
    private Instant parseDate(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value.toString()).atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (DateTimeParseException e) {
            log.warn("抽取日期解析失败，忽略该字段: {}", value);
            return null;
        }
    }

    private String str(Object value) {
        return value == null ? null : value.toString();
    }

    /** snake_case 优先，camelCase 兜底（临时兼容，验收后移除） */
    private String strOf(Map<String, Object> map, String snake, String camel) {
        Object value = map.containsKey(snake) ? map.get(snake) : map.get(camel);
        return str(value);
    }

    private String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first;
        }
        return second;
    }

    /**
     * P2-9：状态机条件推进——只更新状态与时间字段，且必须命中 expectedStatus 才生效。
     * 原实现 updateById 全字段覆盖且不校验当前状态，并发触发会重复抽取；返回 false 即被并发抢占。
     */
    private boolean markStatus(WorldSource source, String targetStatus, String expectedStatus) {
        int updated = sourceMapper.update(null, new LambdaUpdateWrapper<WorldSource>()
                .eq(WorldSource::getId, source.getId())
                .eq(WorldSource::getUserId, source.getUserId())
                .eq(WorldSource::getStatus, expectedStatus)
                .set(WorldSource::getStatus, targetStatus)
                .set(WorldSource::getUpdatedAt, Instant.now()));
        if (updated == 1) {
            source.setStatus(targetStatus);
            return true;
        }
        return false;
    }

    /**
     * P2-13：抽取失败可观测——失败原因落库 fail_reason（前端可见）并写 system 通知。
     * 通知幂等：同一来源只通知一次（(refType=source, refId=sourceId) 查重），重抽失败不重复打扰。
     */
    private void recordExtractionFailure(WorldSource source, Exception e) {
        try {
            String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            if (reason.length() > 480) {
                reason = reason.substring(0, 480) + "...";
            }
            sourceMapper.update(null, new LambdaUpdateWrapper<WorldSource>()
                    .eq(WorldSource::getId, source.getId())
                    .set(WorldSource::getFailReason, reason));

            Long exists = notificationMapper.selectCount(new LambdaQueryWrapper<Notification>()
                    .eq(Notification::getUserId, source.getUserId())
                    .eq(Notification::getRefType, "source")
                    .eq(Notification::getRefId, source.getId()));
            if (exists != null && exists > 0) {
                return;
            }
            Instant now = Instant.now();
            Notification notification = new Notification();
            notification.setUserId(source.getUserId());
            notification.setCategory("system");
            notification.setTitle("文档抽取失败");
            notification.setContent("「" + source.getFileName() + "」解析未成功：" + reason
                    + "。请上传修正后的文件，或换其他格式（PDF/DOCX/TXT）重试。");
            notification.setRefType("source");
            notification.setRefId(source.getId());
            notification.setCreatedAt(now);
            notificationMapper.insert(notification);
        } catch (Exception ex) {
            // 失败可观测属于旁路：不影响主状态机的 failed 落库
            log.warn("抽取失败原因/通知写入降级 sourceId={}: {}", source.getId(), ex.getMessage());
        }
    }

    private String extensionOf(String fileName) {
        int dot = fileName == null ? -1 : fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
