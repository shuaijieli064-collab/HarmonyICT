package com.nexus.insight.dto;

/**
 * 推演时间线事件（P1-1 扩展）：date 为 yyyy-MM-dd，event 为该日发生的关键动作。
 */
public record SimulationTimelineEvent(String date, String event) {
}