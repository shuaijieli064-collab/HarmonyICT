package com.nexus.ingestion.pipeline;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.ai.ExtractionProvider;
import com.nexus.ai.dto.ExtractionRequest;
import com.nexus.ai.dto.OcrRequest;
import com.nexus.ingestion.storage.StorageProvider;
import com.nexus.world.dto.EventCreateRequest;
import com.nexus.world.dto.FactCreateRequest;
import com.nexus.world.entity.SourceChunk;
import com.nexus.world.entity.WorldSource;
import com.nexus.world.mapper.SourceChunkMapper;
import com.nexus.world.mapper.WorldEventMapper;
import com.nexus.world.mapper.WorldSourceMapper;
import com.nexus.world.service.WorldEntityService;
import com.nexus.world.service.WorldEventService;
import com.nexus.world.service.WorldFactService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段四编排链路验证（12-14 契约 6.1 两阶段）：
 * 上传 → 异步抽取 → 暂存待确认（pending_review，不落库）→ 用户确认 → 实体 find-or-create
 * → 事实与事件落库 → 状态机 parsed。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ExtractionPipelineServiceTest {

    @Mock
    private WorldSourceMapper sourceMapper;

    @Mock
    private WorldEventMapper eventMapper;

    @Mock
    private SourceChunkMapper chunkMapper;

    @Captor
    private ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<SourceChunk>> deleteWrapperCaptor;

    @Mock
    private StorageProvider storageProvider;

    @Mock
    private SourceTextExtractor textExtractor;

    @Mock
    private ExtractionProvider extractionProvider;

    @Mock
    private WorldEntityService entityService;

    @Mock
    private WorldFactService factService;

    @Mock
    private WorldEventService eventService;

    @Mock
    private com.nexus.notification.mapper.NotificationMapper notificationMapper;

    private ExtractionPipelineService pipeline;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        // 纯单测无 MyBatis 容器，手工注册 SourceChunk 表元信息，供 LambdaQueryWrapper 解析列名
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                SourceChunk.class);
        pipeline = new ExtractionPipelineService(sourceMapper, eventMapper, chunkMapper, storageProvider, textExtractor,
                extractionProvider, entityService, factService, eventService, objectMapper, notificationMapper,
                new PendingExtractionStore());
        when(sourceMapper.selectById(9L)).thenReturn(pendingSource());
        when(sourceMapper.update(isNull(), org.mockito.ArgumentMatchers.<com.baomidou.mybatisplus.core.conditions.Wrapper<WorldSource>>any()))
                .thenReturn(1);
        when(storageProvider.load(1L, "key-9")).thenReturn("stub".getBytes(StandardCharsets.UTF_8));
        when(entityService.findOrCreateByNormalizedName(any(), anyString(), anyString(), anyString()))
                .thenReturn(100L);
        when(eventMapper.selectCount(any())).thenReturn(0L);
        // 事实 extra 保留 camelCase，用于验证兼容兜底读取
        when(extractionProvider.extract(any())).thenReturn(new ExtractionRequest.ExtractionResult(
                List.of(new ExtractionRequest.ExtractedFact("device", "ThinkPad X1", "price", "8999.00",
                                0.97, Map.of("entityType", "device", "valueType", "number", "unit", "CNY",
                                "normalizedValue", "8999.00", "factStatus", "confirmed",
                                "validFrom", "2026-11-15", "evidence", Map.of("textSnippet", "价格 8999", "page", 2))),
                        new ExtractionRequest.ExtractedFact("organization", "联想", "brand", "ThinkPad",
                                0.9, Map.of("entityType", "organization", "valueType", "string",
                                "factStatus", "inferred"))), 0.93));
    }

    private WorldSource pendingSource() {
        WorldSource source = new WorldSource();
        source.setId(9L);
        source.setUserId(1L);
        source.setSourceType("upload");
        source.setFileName("发票.pdf");
        source.setObsKey("key-9");
        source.setStatus("pending");
        return source;
    }

    /** P2-9 后状态推进走条件 update：捕获 wrapper 列表，用 paramNameValuePairs 断言真实状态值 */
    private java.util.List<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<WorldSource>>
            runAndCaptureWrappers() {
        pipeline.processAsync(1L, 9L);
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<WorldSource>> captor =
                ArgumentCaptor.forClass((Class) com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(sourceMapper, org.mockito.Mockito.atLeastOnce())
                .update(isNull(), captor.capture());
        return captor.getAllValues().stream()
                .map(w -> (com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<WorldSource>) w)
                .toList();
    }

    private boolean hasParamValue(java.util.List<?> wrappers, String value) {
        return wrappers.stream().anyMatch(w ->
                ((com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<WorldSource>) w)
                        .getParamNameValuePairs().containsValue(value));
    }

    @Test
    void extractionGoesToPendingReviewWithoutPersistingThenConfirmPersists() {
        when(textExtractor.extract(eq("pdf"), any())).thenReturn(
                new SourceTextExtractor.ExtractedText("全文内容",
                        List.of(new OcrRequest.OcrResult.TextBlock(1, "第一页", 0.9),
                                new OcrRequest.OcrResult.TextBlock(2, "第二页", 0.9)),
                        0.9));

        // 阶段一：抽取完成 → pending_review，不落库任何事实
        java.util.List<?> wrappers = runAndCaptureWrappers();
        assertTrue(hasParamValue(wrappers, "pending_review"), "状态机应推进到 pending_review");
        verify(entityService, never()).findOrCreateByNormalizedName(any(), any(), any(), any());
        verify(factService, never()).create(any(), any());

        // 预览：返回待入库快照（契约 6.1）
        var preview = pipeline.preview(1L, 9L);
        assertEquals(2, preview.factsCount());
        assertEquals("pending_review", preview.status());
        assertEquals("ThinkPad X1", preview.facts().get(0).subjectName());

        // 阶段二：确认入库 → 实体/事实落库，状态推进 parsed
        var result = pipeline.confirm(1L, 9L, "confirm");
        assertEquals("parsed", result.status());
        assertEquals(2, result.factsCreated());

        // entityType 映射：device→asset、organization→org（extraction-schema 10.6）
        // 事实落库 2 次 + 事件阶段 buildEntityIdMap（默认样例无 entity_id）共 2 次
        verify(entityService, org.mockito.Mockito.times(2)).findOrCreateByNormalizedName(eq(1L), anyString(), anyString(), anyString());

        ArgumentCaptor<FactCreateRequest> factCaptor = ArgumentCaptor.forClass(FactCreateRequest.class);
        verify(factService, org.mockito.Mockito.times(2)).create(eq(1L), factCaptor.capture());
        List<FactCreateRequest> created = factCaptor.getAllValues();

        FactCreateRequest price = created.get(0);
        assertEquals(100L, price.subjectId());
        assertEquals("price", price.predicate());
        assertEquals("number", price.valueType());
        assertEquals("CNY", price.unit());
        assertEquals(9L, price.sourceId());
        assertEquals(new BigDecimal("0.97"), price.confidence());
        assertEquals("confirmed", price.factStatus());
        assertNotNull(price.validFrom());
        assertNotNull(price.evidence());

        FactCreateRequest brand = created.get(1);
        assertEquals("inferred", brand.factStatus());
        assertNull(brand.validFrom());
    }

    @Test
    void pipelineWritesSourceChunksDeleteThenInsertWithUserScope() {
        when(textExtractor.extract(eq("pdf"), any())).thenReturn(
                new SourceTextExtractor.ExtractedText("保修截止 2027-06-01\n\n价格 8999 元",
                        null, null));

        pipeline.processAsync(1L, 9L);

        // 先删后插：删除条件必须同时带 user_id 与 source_id（隔离红线 + 重抽幂等）
        verify(chunkMapper).delete(deleteWrapperCaptor.capture());
        String sql = deleteWrapperCaptor.getValue().getSqlSegment();
        assertTrue(sql.contains("user_id"), "删除分片必须带 user_id: " + sql);
        assertTrue(sql.contains("source_id"), "删除分片必须带 source_id: " + sql);

        ArgumentCaptor<SourceChunk> insertCaptor = ArgumentCaptor.forClass(SourceChunk.class);
        verify(chunkMapper, org.mockito.Mockito.times(1)).insert(insertCaptor.capture());
        List<SourceChunk> inserted = insertCaptor.getAllValues();
        assertEquals(0, inserted.get(0).getChunkIndex());
        assertEquals("保修截止 2027-06-01\n价格 8999 元", inserted.get(0).getContent());
        assertEquals(1L, inserted.get(0).getUserId());
        assertEquals(9L, inserted.get(0).getSourceId());
        assertNotNull(inserted.get(0).getCreatedAt());
        // 分片写入不影响主链路（抽取有内容 → 待确认）
        assertTrue(hasParamValue(runAndCaptureWrappers(), "pending_review"),
                "分片写入不影响主链路状态机");
    }

    @Test
    void pipelineIgnoresChunkWriteFailureAndStillParses() {
        when(textExtractor.extract(eq("pdf"), any())).thenReturn(
                new SourceTextExtractor.ExtractedText("全文内容", null, null));
        when(chunkMapper.delete(any())).thenThrow(new IllegalStateException("db down"));

        assertTrue(hasParamValue(runAndCaptureWrappers(), "pending_review"),
                "分片失败不阻断主链路，状态仍推进");
    }

    @Test
    void emptyResultGoesStraightToParsed() {
        when(textExtractor.extract(eq("pdf"), any())).thenReturn(
                new SourceTextExtractor.ExtractedText("全文内容", null, null));
        when(extractionProvider.extract(any())).thenReturn(new ExtractionRequest.ExtractionResult(
                List.of(), 0));

        assertTrue(hasParamValue(runAndCaptureWrappers(), "parsed"),
                "无内容且无告警应直接 parsed（无需确认）");
        verify(factService, never()).create(any(), any());
    }

    @Test
    void warningsOnlyResultGoesToPendingReview() {
        when(textExtractor.extract(eq("pdf"), any())).thenReturn(
                new SourceTextExtractor.ExtractedText("全文内容", null, null));
        when(extractionProvider.extract(any())).thenReturn(new ExtractionRequest.ExtractionResult(
                List.of(), 0, List.of(), null, Map.of(), null, null,
                List.of("E-LOW-CONF: 置信度过低已丢弃 price")));

        // 契约 6.1/#5：全部被丢弃但存在告警 → 仍进入待确认，告警透出预览
        assertTrue(hasParamValue(runAndCaptureWrappers(), "pending_review"));
        var preview = pipeline.preview(1L, 9L);
        assertEquals(1, preview.warnings().size());
        assertTrue(preview.warnings().get(0).startsWith("E-LOW-CONF"));
    }

    @Test
    void discardSkipsPersistenceAndMarksParsed() {
        when(textExtractor.extract(eq("pdf"), any())).thenReturn(
                new SourceTextExtractor.ExtractedText("全文内容", null, null));

        pipeline.processAsync(1L, 9L);
        var result = pipeline.confirm(1L, 9L, "discard");

        assertEquals("parsed", result.status());
        assertEquals(0, result.factsCreated());
        assertEquals(0, result.eventsCreated());
        verify(factService, never()).create(any(), any());
        verify(eventService, never()).create(any(), any());
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<WorldSource>> captor =
                ArgumentCaptor.forClass((Class) com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(sourceMapper, org.mockito.Mockito.atLeastOnce()).update(isNull(), captor.capture());
        assertTrue(captor.getAllValues().stream()
                        .map(w -> (com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<WorldSource>) w)
                        .anyMatch(w -> w.getParamNameValuePairs().containsValue("parsed")),
                "discard 后状态应推进 parsed");
    }

    @Test
    void pipelineMarksFailedWhenExtractionThrows() {
        when(textExtractor.extract(anyString(), any())).thenReturn(
                new SourceTextExtractor.ExtractedText("全文内容", null, null));
        when(extractionProvider.extract(any()))
                .thenThrow(new com.nexus.common.exception.BizException(
                        com.nexus.common.result.ResultCode.EXTRACTION_SCHEMA));

        assertTrue(hasParamValue(runAndCaptureWrappers(), "failed"),
                "抽取失败状态机应推进到 failed");
        verify(factService, org.mockito.Mockito.never()).create(any(), any());
    }

    @Test
    void pipelineSkipsNonPendingSource() {
        WorldSource parsed = pendingSource();
        parsed.setStatus("parsed");
        when(sourceMapper.selectById(9L)).thenReturn(parsed);

        pipeline.processAsync(1L, 9L);

        verify(sourceMapper, org.mockito.Mockito.never())
                .update(isNull(), org.mockito.ArgumentMatchers.any());
        verify(extractionProvider, org.mockito.Mockito.never()).extract(any());
    }

    @Test
    void pipelineRejectsForeignSource() {
        when(sourceMapper.selectById(9L)).thenReturn(pendingSource());

        pipeline.processAsync(2L, 9L);

        verify(sourceMapper, org.mockito.Mockito.never())
                .update(isNull(), org.mockito.ArgumentMatchers.any());
        assertTrue(true);
    }

    @Test
    void confirmPersistsEventWithEntityMappingAndUtcTime() {
        when(textExtractor.extract(anyString(), any())).thenReturn(
                new SourceTextExtractor.ExtractedText("全文内容", null, null));
        when(extractionProvider.extract(any())).thenReturn(new ExtractionRequest.ExtractionResult(
                List.of(new ExtractionRequest.ExtractedFact("device", "ThinkPad X1", "price", "8999.00",
                        0.97, Map.of("entity_id", "ent_1", "entity_type", "device",
                                "evidence", Map.of("text_snippet", "价格 8999")))),
                0.97,
                List.of(new ExtractionRequest.ExtractedEvent(
                        "event_1", "asset", "购买笔记本", "2026-11-15T00:00:00Z", null, null,
                        List.of("ent_1"), 0.92, "9",
                        Map.of("text_snippet", "购买日期：2026-11-15"))),
                null, Map.of(), "zh-CN", null));

        pipeline.processAsync(1L, 9L);
        pipeline.confirm(1L, 9L, "confirm");

        ArgumentCaptor<EventCreateRequest> captor = ArgumentCaptor.forClass(EventCreateRequest.class);
        verify(eventService).create(eq(1L), captor.capture());
        EventCreateRequest created = captor.getValue();
        assertEquals(100L, created.entityId());
        assertEquals("asset", created.eventType());
        assertEquals("购买笔记本", created.title());
        assertEquals("购买日期：2026-11-15", created.description());
        assertEquals(Instant.parse("2026-11-15T00:00:00Z"), created.occurredAt());
        assertEquals(9L, created.sourceId());
    }

    @Test
    void confirmSkipsDuplicateEvent() {
        when(textExtractor.extract(anyString(), any())).thenReturn(
                new SourceTextExtractor.ExtractedText("全文内容", null, null));
        when(eventMapper.selectCount(any())).thenReturn(1L);
        stubSingleEvent("2026-11-15T00:00:00Z");

        pipeline.processAsync(1L, 9L);
        pipeline.confirm(1L, 9L, "confirm");

        verify(eventService, never()).create(any(), any());
    }

    @Test
    void confirmSkipsEventWithoutAnyTime() {
        when(textExtractor.extract(anyString(), any())).thenReturn(
                new SourceTextExtractor.ExtractedText("全文内容", null, null));
        stubSingleEvent(null);

        pipeline.processAsync(1L, 9L);
        pipeline.confirm(1L, 9L, "confirm");

        verify(eventService, never()).create(any(), any());
    }

    @Test
    void confirmRejectsNonReviewSource() {
        WorldSource parsed = pendingSource();
        parsed.setStatus("parsed");
        when(sourceMapper.selectById(9L)).thenReturn(parsed);

        org.junit.jupiter.api.Assertions.assertThrows(
                com.nexus.common.exception.BizException.class,
                () -> pipeline.confirm(1L, 9L, "confirm"),
                "非 pending_review 来源确认应拒绝（90014）");
        verify(factService, never()).create(any(), any());
    }

    private void stubSingleEvent(String startAt) {
        when(extractionProvider.extract(any())).thenReturn(new ExtractionRequest.ExtractionResult(
                List.of(),
                0,
                List.of(new ExtractionRequest.ExtractedEvent(
                        "event_1", "asset", "购买笔记本", startAt, null, null,
                        List.of("ent_1"), 0.92, "9",
                        Map.of("text_snippet", "购买日期：2026-11-15"))),
                null, Map.of(), "zh-CN", null));
    }
}
