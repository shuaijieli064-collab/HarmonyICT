package com.nexus.ingestion.service.impl;

import com.nexus.common.exception.BizException;
import com.nexus.common.result.ResultCode;
import com.nexus.ingestion.pipeline.ExtractionPipelineService;
import com.nexus.ingestion.storage.PresignedDownload;
import com.nexus.ingestion.storage.StorageProvider;
import com.nexus.world.dto.SourceDownloadUrlResponse;
import com.nexus.world.entity.WorldSource;
import com.nexus.world.mapper.WorldSourceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 契约 4.5 download-url：预签名形态 / 本地回退形态 / 跨用户归属校验。
 */
@ExtendWith(MockitoExtension.class)
class SourceServiceImplTest {

    @Mock
    private WorldSourceMapper sourceMapper;
    @Mock
    private StorageProvider storageProvider;
    @Mock
    private ExtractionPipelineService pipelineService;

    private SourceServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new SourceServiceImpl(sourceMapper, storageProvider, pipelineService);
    }

    @Test
    void returnsPresignedLinkWhenProviderSupportsIt() {
        stubSource(7L, "7/202611/a.pdf");
        Instant expiresAt = Instant.parse("2026-11-29T11:30:00Z");
        when(storageProvider.providerName()).thenReturn("huawei-obs");
        when(storageProvider.presignDownload(7L, "7/202611/a.pdf"))
                .thenReturn(Optional.of(new PresignedDownload("https://signed.example/a.pdf?Signature=x", expiresAt)));

        SourceDownloadUrlResponse resp = service.getDownloadUrl(7L, 45L);

        assertEquals(45L, resp.sourceId());
        assertEquals("huawei-obs", resp.provider());
        assertEquals("https://signed.example/a.pdf?Signature=x", resp.url());
        assertEquals(expiresAt, resp.expiresAt());
    }

    @Test
    void fallsBackToContentPathWhenProviderCannotPresign() {
        stubSource(7L, "7/202611/a.pdf");
        when(storageProvider.providerName()).thenReturn("local");
        when(storageProvider.presignDownload(7L, "7/202611/a.pdf")).thenReturn(Optional.empty());

        SourceDownloadUrlResponse resp = service.getDownloadUrl(7L, 45L);

        assertEquals("local", resp.provider());
        assertEquals("/api/v1/sources/45/content", resp.url());
        assertNull(resp.expiresAt());
    }

    @Test
    void foreignSourceIsRejectedBeforeTouchingStorage() {
        when(sourceMapper.selectOne(any())).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.getDownloadUrl(8L, 45L));

        assertEquals(ResultCode.RESOURCE_NOT_FOUND, ex.getResultCode());
    }

    private void stubSource(long userId, String key) {
        WorldSource source = new WorldSource();
        source.setId(45L);
        source.setUserId(userId);
        source.setObsKey(key);
        source.setFileName("a.pdf");
        source.setStatus("parsed");
        when(sourceMapper.selectOne(any())).thenReturn(source);
    }
}
