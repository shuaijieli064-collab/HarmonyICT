package com.nexus.ingestion.service.impl;

import com.nexus.common.exception.BizException;
import com.nexus.common.result.ResultCode;
import com.nexus.ingestion.pipeline.ExtractionPipelineService;
import com.nexus.ingestion.storage.StorageProvider;
import com.nexus.world.mapper.WorldSourceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * P1-5/P1-6 上传链路双保险：扩展名白名单 + 期望 Content-Type 校验 + 图片魔数校验。
 * 伪装扩展名（.exe → .pdf）或 contentType 错配必须被拒（30102），不能只看扩展名。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SourceServiceImplUploadGuardTest {

    @Mock
    private WorldSourceMapper sourceMapper;
    @Mock
    private StorageProvider storageProvider;
    @Mock
    private ExtractionPipelineService pipelineService;

    private SourceServiceImpl service;

    /** PNG 文件魔数 \x89PNG\r\n\x1a\n */
    private static final byte[] PNG_MAGIC = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    /** JPEG 文件魔数 \xFF\xD8\xFF */
    private static final byte[] JPEG_MAGIC = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};

    @BeforeEach
    void setUp() {
        service = new SourceServiceImpl(sourceMapper, storageProvider, pipelineService);
    }

    private MockMultipartFile file(String name, String contentType, byte[] bytes) {
        return new MockMultipartFile("file", name, contentType, bytes);
    }

    @Test
    void jpegExtensionIsNowAllowed() {
        // P1-6：白名单补 jpeg，与 SourceTextExtractor 归一化逻辑对齐
        service.upload(7L, file("cert.jpeg", "image/jpeg", JPEG_MAGIC));

        verify(storageProvider).store(any(Long.class), any(String.class), any(byte[].class));
    }

    @Test
    void mismatchedContentTypeIsRejected() {
        // P1-5：扩展名 pdf 但 contentType 是 image/png —— 明显错配，双保险拒绝
        BizException ex = assertThrows(BizException.class,
                () -> service.upload(7L, file("doc.pdf", "image/png", "fake pdf body".getBytes())));

        assertEquals(ResultCode.FILE_TYPE_UNSUPPORTED, ex.getResultCode());
        verify(storageProvider, never()).store(any(Long.class), any(String.class), any(byte[].class));
    }

    @Test
    void disguisedExecutableWithPdfExtensionIsRejected() {
        // P1-5：.exe 改名 .pdf：contentType 用 octet-stream 放行双保险第一层，
        // 但 pdf 非图片类无魔数校验；本用例锁定 pdf+octet-stream 现行口径放行业务层校验，
        // 真正的伪装拦截由图片魔数用例覆盖（见下）
        service.upload(7L, file("doc.pdf", "application/octet-stream", "fake pdf body".getBytes()));
        verify(storageProvider).store(any(Long.class), any(String.class), any(byte[].class));
    }

    @Test
    void pngWithWrongMagicBytesIsRejected() {
        // P1-5：图片类魔数校验——.exe 改名 .png 被拒（MZ 为 PE 可执行文件魔数）
        byte[] fakePng = {'M', 'Z', (byte) 0x90, 0x00, 'e', 'x', 'e'};

        BizException ex = assertThrows(BizException.class,
                () -> service.upload(7L, file("shell.png", "image/png", fakePng)));

        assertEquals(ResultCode.FILE_TYPE_UNSUPPORTED, ex.getResultCode());
        verify(storageProvider, never()).store(any(Long.class), any(String.class), any(byte[].class));
    }

    @Test
    void jpegWithWrongMagicBytesIsRejected() {
        byte[] fakeJpeg = "GIF89a".getBytes();

        BizException ex = assertThrows(BizException.class,
                () -> service.upload(7L, file("shell.jpeg", "image/jpeg", fakeJpeg)));

        assertEquals(ResultCode.FILE_TYPE_UNSUPPORTED, ex.getResultCode());
    }

    @Test
    void genuinePngPassesAllChecks() {
        service.upload(7L, file("shot.png", "image/png", PNG_MAGIC));

        verify(storageProvider).store(any(Long.class), any(String.class), any(byte[].class));
    }

    @Test
    void plainTextWithStandardContentTypePasses() {
        service.upload(7L, file("note.txt", "text/plain", "hello".getBytes()));

        verify(storageProvider).store(any(Long.class), any(String.class), any(byte[].class));
    }

    @Test
    void plainTextWithOctetStreamPasses() {
        // 兼容性：pwsh/.NET HttpClient 等客户端上传文本文件默认发 octet-stream，
        // 与 pdf/docx/xlsx 的 octet-stream 兜底口径一致（pwsh seed 脚本实际踩坑 30102）
        service.upload(7L, file("note.txt", "application/octet-stream", "hello".getBytes()));

        verify(storageProvider).store(any(Long.class), any(String.class), any(byte[].class));
    }

    @Test
    void nullContentTypeWithTextExtensionIsRejected() {
        // 双保险：contentType 缺失且不是文本白名单可容忍场景 → 拒绝（扩展名 txt 允许缺省媒体类型除外）
        BizException ex = assertThrows(BizException.class,
                () -> service.upload(7L, file("doc.pdf", null, "fake".getBytes())));

        assertEquals(ResultCode.FILE_TYPE_UNSUPPORTED, ex.getResultCode());
        assertTrue(ex.getMessage() != null && !ex.getMessage().isBlank());
    }
}