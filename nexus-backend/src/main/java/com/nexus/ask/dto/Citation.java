package com.nexus.ask.dto;

/**
 * 回答引用，契约见 docs/final-version-sprint.md 第 1 节（冻结）。
 * 前端约定：answer 文本中的 [n] 对应 citations[n-1]。
 *
 * @param type       fact / event / source（source 为原文分片，可跳转原文片段）
 * @param id         记录 id：fact → 事实 id；event → 事件 id；source → 分片 id
 * @param snippet    引用摘要，事实形如 warranty_until=2027-06-01
 * @param sourceId   来源资料 id（人工录入为 null）
 * @param sourceName 来源文件名（人工录入为 null）
 */
public record Citation(String type, Long id, String snippet, Long sourceId, String sourceName) {
}
