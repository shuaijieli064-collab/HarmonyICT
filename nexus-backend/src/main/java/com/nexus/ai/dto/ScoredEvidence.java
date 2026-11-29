package com.nexus.ai.dto;

/**
 * 带相关性得分的证据项。得分由重排器给出：词面打分恒在，MaaS 重排可用时覆盖排序。
 *
 * @param item  证据
 * @param score 相关性得分（越大越相关；词面分约 0-6）
 */
public record ScoredEvidence(EvidenceItem item, double score) {
}
