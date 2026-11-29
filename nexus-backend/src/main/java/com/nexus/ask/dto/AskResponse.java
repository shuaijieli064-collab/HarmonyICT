package com.nexus.ask.dto;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;

/**
 * 问答响应，字段严格按冻结契约：answer / confidence / citations / retrievedAt。
 * confidence 由证据相关度与事实置信度计算，不取模型自报值。
 */
public record AskResponse(
        String answer,
        Double confidence,
        List<Citation> citations,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ss'Z'", timezone = "UTC")
        Instant retrievedAt) {
}
