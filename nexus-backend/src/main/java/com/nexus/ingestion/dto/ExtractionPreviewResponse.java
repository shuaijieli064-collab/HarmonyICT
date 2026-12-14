package com.nexus.ingestion.dto;

import java.util.List;

/**
 * 抽取预览响应（12-14 增补契约 6.1，审查问题 #1/#5）。
 * 仅 status=pending_review 的来源可预览；facts/events 为待入库内容快照，
 * warnings 为抽取过程告警（低置信度丢弃、无法识别主体名称等），前端确认卡片必须完整展示。
 */
public record ExtractionPreviewResponse(
        Long sourceId,
        String fileName,
        String status,
        int factsCount,
        int eventsCount,
        List<PreviewFact> facts,
        List<PreviewEvent> events,
        List<String> warnings) {

    /** 待入库事实快照 */
    public record PreviewFact(String subjectType, String subjectName, String predicate,
                              String objectValue, double confidence) {
    }

    /** 待入库事件快照 */
    public record PreviewEvent(String eventType, String title, String occurredAt, double confidence) {
    }
}
