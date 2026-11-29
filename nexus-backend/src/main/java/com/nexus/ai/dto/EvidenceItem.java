package com.nexus.ai.dto;

import java.time.Instant;

/**
 * Ask NEXUS 的候选证据项（最终版冲刺 P0-1）。A 侧检索层按 user_id 召回后产出，交给 B 侧重排与问答引擎。
 * 与前端契约 citations 的映射：type/id/snippet/sourceId/sourceName 一一对应，其余字段只用于重排打分与 Prompt 渲染。
 *
 * @param type           fact / event / chunk（对应 citations.type 的 fact / event / source）
 * @param id             记录主键（fact id / event id / chunk id）
 * @param sourceId       来源资料 id，可为 null（人工录入）
 * @param sourceName     来源文件名
 * @param subjectName    事实主语实体名 / 事件关联实体名
 * @param predicate      事实谓词；事件为 eventType；分片为 null
 * @param snippet        引用摘要（citations.snippet），事实形如 {@code warranty_until=2027-06-01}
 * @param evidence       原始证据文本（事实 evidence / 事件 description / 原文分片）
 * @param occurredAt     事件发生时间
 * @param confidence     事实置信度
 * @param page           分片所属页码
 * @param entityMatched  问题中是否直接点到了该证据的主体/实体名（强相关信号）
 */
public record EvidenceItem(String type, Long id, Long sourceId, String sourceName,
                           String subjectName, String predicate, String snippet, String evidence,
                           Instant occurredAt, Double confidence, Integer page, boolean entityMatched) {

    public static final String TYPE_FACT = "fact";
    public static final String TYPE_EVENT = "event";
    public static final String TYPE_CHUNK = "chunk";

    /** citations.type 取值：原文分片对前端暴露为 source */
    public String citationType() {
        return TYPE_CHUNK.equals(type) ? "source" : type;
    }

    /**
     * 证据编号，供模型在回答中标注引用（契约约定形如 [sourceId|factId]）。
     * 事件与分片用 evt_ / chk_ 前缀区分，避免与事实 id 混淆。
     */
    public String label() {
        String src = sourceId == null ? "-" : sourceId.toString();
        return switch (type) {
            case TYPE_EVENT -> "[" + src + "|evt_" + id + "]";
            case TYPE_CHUNK -> "[" + src + "|chk_" + id + "]";
            default -> "[" + src + "|" + id + "]";
        };
    }

    /** 用于打分的相关性文本 */
    public String scoringText() {
        return (subjectName + " " + predicate + " " + snippet + " " + evidence + " " + sourceName)
                .toLowerCase();
    }
}
