package com.nexus.ingestion.dto;

import java.util.List;

/**
 * 抽取确认响应（12-14 增补契约 6.1）：confirm 返回落库条数，discard 返回 0；
 * warnings 回传抽取告警，供前端在确认后仍可提示（如低置信度丢弃明细）。
 */
public record ExtractionConfirmResponse(
        Long sourceId,
        String status,
        int factsCreated,
        int eventsCreated,
        List<String> warnings) {
}
