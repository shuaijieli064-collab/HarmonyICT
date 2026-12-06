package com.nexus.common.exception;

import com.nexus.common.result.Result;
import com.nexus.common.result.ResultCode;
import org.junit.jupiter.api.Test;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P0-1 multipart 大小限制：容器层拒绝（Spring 默认 1MB）必须映射为契约 30103，
 * 不能落入兜底 500（INTERNAL_ERROR）。
 */
class GlobalExceptionHandlerUploadTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void maxUploadSizeExceededExceptionReturnsFileTooLarge30103() {
        MaxUploadSizeExceededException e = new MaxUploadSizeExceededException(20L * 1024 * 1024);

        Result<Void> result = handler.handleMaxUpload(e);

        assertEquals(ResultCode.FILE_TOO_LARGE.getCode(), result.code(), "应返回契约 30103 而非兜底 500");
        assertTrue(result.message() != null && !result.message().isBlank(), "message 应为中文友好提示");
        assertNull(result.data());
    }
}