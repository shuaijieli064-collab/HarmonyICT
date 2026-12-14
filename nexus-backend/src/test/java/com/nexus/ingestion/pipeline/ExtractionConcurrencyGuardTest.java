package com.nexus.ingestion.pipeline;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.ai.ExtractionProvider;
import com.nexus.ai.dto.OcrRequest;
import com.nexus.common.result.ResultCode;
import com.nexus.ingestion.storage.StorageProvider;
import com.nexus.notification.entity.Notification;
import com.nexus.notification.mapper.NotificationMapper;
import com.nexus.world.entity.SourceChunk;
import com.nexus.world.entity.WorldSource;
import com.nexus.world.mapper.SourceChunkMapper;
import com.nexus.world.mapper.WorldEventMapper;
import com.nexus.world.mapper.WorldSourceMapper;
import com.nexus.world.service.WorldEntityService;
import com.nexus.world.service.WorldEventService;
import com.nexus.world.service.WorldFactService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.mockito.stubbing.OngoingStubbing;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * P2-9 / P2-13：抽取状态机并发防护与失败可观测。
 * - 状态推进改条件更新（expectedStatus 闸门）：并发触发同一来源时抢不到即跳过，不重复抽取；
 * - 抽取失败回填 fail_reason（前端可见原因）并写 system 通知（同一来源只通知一次）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ExtractionConcurrencyGuardTest {

    @Mock
    private WorldSourceMapper sourceMapper;
    @Mock
    private WorldEventMapper eventMapper;
    @Mock
    private SourceChunkMapper chunkMapper;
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
    private NotificationMapper notificationMapper;

    private ExtractionPipelineService pipeline;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), WorldSource.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), SourceChunk.class);
    }

    @BeforeEach
    void setUp() {
        pipeline = new ExtractionPipelineService(sourceMapper, eventMapper, chunkMapper, storageProvider,
                textExtractor, extractionProvider, entityService, factService, eventService,
                objectMapper, notificationMapper, new PendingExtractionStore());
        when(sourceMapper.selectById(9L)).thenReturn(pendingSource());
        when(sourceMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(storageProvider.load(1L, "key-9")).thenReturn("stub".getBytes(StandardCharsets.UTF_8));
        when(entityService.findOrCreateByNormalizedName(any(), any(), any(), any())).thenReturn(100L);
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

    private void stubHappyText() {
        when(textExtractor.extract(eq("pdf"), any())).thenReturn(
                new SourceTextExtractor.ExtractedText("全文内容", null, null));
        when(extractionProvider.extract(any())).thenReturn(
                new com.nexus.ai.dto.ExtractionRequest.ExtractionResult(List.of(), 0));
    }

    private OngoingStubbing<Integer> stubConditionalUpdate() {
        return when(sourceMapper.update(isNull(), any(Wrapper.class)));
    }

    @Test
    void conditionalUpdateLossSkipsWholePipeline() {
        // 并发场景：另一线程已把 pending → parsing，本线程条件更新抢不到（0 行）
        stubConditionalUpdate().thenReturn(0);
        stubHappyText();

        pipeline.processAsync(1L, 9L);

        verify(extractionProvider, never()).extract(any());
        verify(factService, never()).create(any(), any());
    }

    @Test
    void failurePersistsFailReasonAndWritesSystemNotification() {
        stubHappyText();
        when(extractionProvider.extract(any())).thenThrow(
                new com.nexus.common.exception.BizException(ResultCode.EXTRACTION_SCHEMA));
        when(notificationMapper.selectCount(any())).thenReturn(0L);

        pipeline.processAsync(1L, 9L);

        // 失败原因落库：存在一次仅 set fail_reason 的条件更新（不覆盖状态机字段）
        ArgumentCaptor<Wrapper<WorldSource>> wrapperCaptor =
                ArgumentCaptor.forClass((Class) Wrapper.class);
        verify(sourceMapper, times(3)).update(isNull(), wrapperCaptor.capture());
        List<String> sqls = wrapperCaptor.getAllValues().stream()
                .map(w -> String.valueOf(((com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<WorldSource>) w)
                        .getSqlSet())).toList();
        assertTrue(sqls.stream().anyMatch(s -> s != null && s.contains("fail_reason")),
                "失败原因必须落库 fail_reason: " + sqls);

        // system 通知：category=system / refType=source / refId=来源 id
        ArgumentCaptor<Notification> notificationCaptor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationMapper).insert(notificationCaptor.capture());
        Notification notification = notificationCaptor.getValue();
        assertEquals("system", notification.getCategory());
        assertEquals("source", notification.getRefType());
        assertEquals(9L, notification.getRefId());
        assertEquals(1L, notification.getUserId());
        assertTrue(notification.getTitle() != null && notification.getTitle().contains("抽取失败"));
    }

    @Test
    void failureNotificationIsIdempotentPerSource() {
        // 重抽同一来源再次失败：已有通知则不再重复打扰
        stubHappyText();
        when(extractionProvider.extract(any())).thenThrow(
                new com.nexus.common.exception.BizException(ResultCode.EXTRACTION_SCHEMA));
        when(notificationMapper.selectCount(any())).thenReturn(1L);

        pipeline.processAsync(1L, 9L);

        verify(notificationMapper, never()).insert(any(Notification.class));
    }
}