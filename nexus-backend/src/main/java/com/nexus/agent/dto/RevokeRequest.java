package com.nexus.agent.dto;

import jakarta.validation.constraints.NotNull;

/**
 * 撤销已授权执行动作的请求（P1-2）：撤销后任务/事实回到执行前状态，动作日志置 reverted。
 */
public record RevokeRequest(
        @NotNull(message = "logId 不能为空")
        Long logId) {
}