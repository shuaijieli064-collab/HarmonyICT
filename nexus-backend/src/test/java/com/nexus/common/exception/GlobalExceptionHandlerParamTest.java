package com.nexus.common.exception;

import com.nexus.common.result.Result;
import com.nexus.common.result.ResultCode;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * P1-4 全局异常处理补全：参数校验类异常一律映射契约 90001（PARAM_INVALID），不再落兜底 500。
 */
class GlobalExceptionHandlerParamTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void typeMismatchReturnsParamInvalid() {
        MethodArgumentTypeMismatchException e = new MethodArgumentTypeMismatchException(
                "abc", Integer.class, "page", null, new NumberFormatException("abc"));

        Result<Void> result = handler.handleTypeMismatch(e);

        assertEquals(ResultCode.PARAM_INVALID.getCode(), result.code());
        assertNotNull(result.message());
    }

    @Test
    void missingParameterReturnsParamInvalid() {
        MissingServletRequestParameterException e =
                new MissingServletRequestParameterException("pageSize", "int");

        Result<Void> result = handler.handleMissingParam(e);

        assertEquals(ResultCode.PARAM_INVALID.getCode(), result.code());
        assertNotNull(result.message());
    }

    @Test
    void unsupportedMediaTypeReturnsParamInvalid() {
        HttpMediaTypeNotSupportedException e =
                new HttpMediaTypeNotSupportedException(MediaType.TEXT_XML, List.of(MediaType.APPLICATION_JSON));

        Result<Void> result = handler.handleMediaType(e);

        assertEquals(ResultCode.PARAM_INVALID.getCode(), result.code());
        assertNotNull(result.message());
    }

    @Test
    void constraintViolationReturnsParamInvalid() {
        ConstraintViolationException e = new ConstraintViolationException("pageSize must be positive", Set.of());

        Result<Void> result = handler.handleConstraintViolation(e);

        assertEquals(ResultCode.PARAM_INVALID.getCode(), result.code());
        assertNotNull(result.message());
    }
}