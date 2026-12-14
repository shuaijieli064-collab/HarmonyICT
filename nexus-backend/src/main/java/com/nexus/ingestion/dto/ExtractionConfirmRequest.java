package com.nexus.ingestion.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 抽取确认请求（12-14 增补契约 6.1）：confirm 按预览结果落库，discard 丢弃抽取内容。
 */
public record ExtractionConfirmRequest(

        @NotBlank(message = "action 不能为空")
        @Pattern(regexp = "confirm|discard", message = "action 仅支持 confirm / discard")
        String action) {
}
