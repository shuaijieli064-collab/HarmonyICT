package com.nexus.agent.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.agent.entity.AgentActionLog;
import com.nexus.agent.mapper.AgentActionLogMapper;
import com.nexus.agent.util.AgentAuditSupport;
import com.nexus.common.exception.BizException;
import com.nexus.common.result.ResultCode;
import com.nexus.task.dto.TaskCreateRequest;
import com.nexus.task.dto.TaskResponse;
import com.nexus.task.service.TaskService;
import com.nexus.world.dto.EventCreateRequest;
import com.nexus.world.dto.EventResponse;
import com.nexus.world.dto.FactResponse;
import com.nexus.world.dto.FactUpdateRequest;
import com.nexus.world.entity.WorldFact;
import com.nexus.world.mapper.WorldFactMapper;
import com.nexus.world.service.WorldEventService;
import com.nexus.world.service.WorldFactService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Agent 已授权动作执行器。
 * 解决 B review 反馈的缺口：authorize(approve=true) 之后只改状态不真正执行，pending 动作永久挂起。
 * 现在授权后立即逐条执行：create_task 真实落库任务、update_fact 走事实链式失效，单条失败标 failure 不影响其他动作。
 * 未登记的 actionType 保持 pending（不臆造语义），待登记执行逻辑。
 *
 * P1-2 Agent 闭环：
 * - 执行幂等：先以原子条件更新（pending → executing）抢占，并发双击授权时第二请求抢占失败直接跳过，不产生重复任务；
 * - before/after 审计：update_fact 执行前后值写入 payload.audit，操作人随 authorizedBy/revokedBy 落库；
 * - 撤销：revert 把任务/事实回退到执行前状态，动作日志置 reverted，历史链保留可追溯。
 */
@Component
public class AgentActionExecutor {

    private static final Logger log = LoggerFactory.getLogger(AgentActionExecutor.class);

    private final AgentActionLogMapper logMapper;
    private final TaskService taskService;
    private final WorldFactService factService;
    private final WorldFactMapper factMapper;
    private final WorldEventService eventService;
    private final ObjectMapper objectMapper;

    public AgentActionExecutor(AgentActionLogMapper logMapper, TaskService taskService,
                               WorldFactService factService, WorldFactMapper factMapper,
                               WorldEventService eventService, ObjectMapper objectMapper) {
        this.logMapper = logMapper;
        this.taskService = taskService;
        this.factService = factService;
        this.factMapper = factMapper;
        this.eventService = eventService;
        this.objectMapper = objectMapper;
    }

    /**
     * 执行指定 run 下已授权（authorized=true）且待执行的（result=pending）动作。
     * 每条动作执行前先原子抢占（pending → executing）：同一动作并发触发只会成功一次。
     *
     * 为什么不加外层 @Transactional（P2-10）：外层事务下内层 service（REQUIRED 传播）抛异常时
     * 即使被 catch，事务也已标记 rollback-only，单条动作失败会污染整批（提交时
     * UnexpectedRollbackException 全部回滚）。每条动作靠内层 service 自带事务原子执行，
     * 失败只影响自身（markResult 独立提交）。
     *
     * @return 实际执行成功数
     */
    public int executeAuthorized(Long userId, Long runId) {
        List<AgentActionLog> pending = logMapper.selectList(new LambdaQueryWrapper<AgentActionLog>()
                .eq(AgentActionLog::getUserId, userId)
                .eq(AgentActionLog::getRunId, runId)
                .eq(AgentActionLog::getAuthorized, true)
                .eq(AgentActionLog::getResult, "pending"));
        int success = 0;
        for (AgentActionLog actionLog : pending) {
            // 原子抢占：仅 pending 可执行；并发授权请求中抢不到的跳过（幂等键口径）
            int claimed = logMapper.update(null, new LambdaUpdateWrapper<AgentActionLog>()
                    .eq(AgentActionLog::getId, actionLog.getId())
                    .eq(AgentActionLog::getResult, "pending")
                    .set(AgentActionLog::getResult, "executing")
                    .set(AgentActionLog::getUpdatedAt, Instant.now()));
            if (claimed != 1) {
                continue;
            }
            actionLog.setResult("executing");
            try {
                executeOne(userId, actionLog);
                success++;
            } catch (Exception e) {
                // 单条失败不影响其余动作；失败原因随 audit 段落库，供前端时间线展示
                log.warn("动作执行失败: logId={}, type={}, reason={}",
                        actionLog.getId(), actionLog.getActionType(), e.getMessage());
                actionLog.setPayload(AgentAuditSupport.write(actionLog.getPayload(),
                        "failureReason", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
                markResult(actionLog, "failure");
            }
        }
        return success;
    }

    private void executeOne(Long userId, AgentActionLog actionLog) {
        // 执行路径再次校验白名单与级别，防止历史数据或绕过编排器写入的危险动作被执行
        String actionType = actionLog.getActionType();
        if (AgentCapabilityCatalog.isForbidden(actionType)) {
            throw new BizException(ResultCode.AGENT_PERMISSION_DENIED, "禁止执行高风险动作: " + actionType);
        }
        String level = actionLog.getLevel();
        if (level != null && !List.of("L0", "L1", "L2").contains(level)) {
            throw new BizException(ResultCode.AGENT_PERMISSION_DENIED, "非法操作级别: " + level);
        }
        Map<String, Object> payload = parsePayload(actionLog.getPayload());
        switch (actionLog.getActionType() == null ? "" : actionLog.getActionType()) {
            case "create_task" -> {
                TaskResponse task = taskService.create(userId, toTaskRequest(payload));
                actionLog.setTargetType("task");
                actionLog.setTargetId(task.id());
                markResult(actionLog, "success");
                log.info("Agent 动作 create_task 执行成功: runId={}, taskId={}", actionLog.getRunId(), task.id());
            }
            case "update_fact" -> {
                Long factId = requireLong(payload, "factId");
                // before/after 审计（P1-2）：执行前后值落 payload.audit，供审计轨迹展示
                FactResponse before = factService.get(userId, factId);
                FactResponse fact = factService.update(userId, factId,
                        new FactUpdateRequest(requireString(payload, "objectValue")));
                actionLog.setPayload(AgentAuditSupport.write(actionLog.getPayload(), Map.of(
                        "beforeValue", before == null || before.objectValue() == null ? "" : before.objectValue(),
                        "afterValue", fact.objectValue() == null ? "" : fact.objectValue())));
                actionLog.setTargetType("fact");
                actionLog.setTargetId(fact.id());
                markResult(actionLog, "success");
                log.info("Agent 动作 update_fact 执行成功: runId={}, newFactId={}", actionLog.getRunId(), fact.id());
            }
            case "create_event" -> {
                EventResponse event = eventService.create(userId, toEventRequest(payload));
                actionLog.setTargetType("event");
                actionLog.setTargetId(event.id());
                markResult(actionLog, "success");
                log.info("Agent 动作 create_event 执行成功: runId={}, eventId={}",
                        actionLog.getRunId(), event.id());
            }
            default -> {
                // 未登记类型不臆造执行语义：回退抢占状态，继续等待登记
                log.debug("未登记的 Agent 动作类型，保持 pending: {}", actionLog.getActionType());
                logMapper.update(null, new LambdaUpdateWrapper<AgentActionLog>()
                        .eq(AgentActionLog::getId, actionLog.getId())
                        .eq(AgentActionLog::getResult, "executing")
                        .set(AgentActionLog::getResult, "pending")
                        .set(AgentActionLog::getUpdatedAt, Instant.now()));
                actionLog.setResult("pending");
            }
        }
    }

    /**
     * 撤销已成功执行的动作（P1-2）：任务/事实回到执行前状态，动作日志置 reverted。
     * 仅 result=success 可撤销；撤销人随 revokedBy 落 audit；事实回退保留 supersede 历史链（可追溯）。
     */
    @Transactional
    public void revert(Long userId, Long runId, Long logId) {
        AgentActionLog actionLog = logMapper.selectById(logId);
        if (actionLog == null || !userId.equals(actionLog.getUserId()) || !runId.equals(actionLog.getRunId())) {
            throw new BizException(ResultCode.AGENT_PERMISSION_DENIED, "撤销目标不属于该执行或当前用户");
        }
        if (!"success".equals(actionLog.getResult())) {
            throw new BizException(ResultCode.PARAM_INVALID, "仅成功执行的动作可撤销");
        }
        switch (actionLog.getActionType() == null ? "" : actionLog.getActionType()) {
            case "create_task" -> {
                if (actionLog.getTargetId() == null) {
                    throw new BizException(ResultCode.PARAM_INVALID, "动作缺少目标任务 id，无法撤销");
                }
                taskService.changeStatus(userId, actionLog.getTargetId(), "cancelled");
                log.info("Agent 动作撤销成功: runId={}, logId={}, task {} 已取消",
                        runId, logId, actionLog.getTargetId());
            }
            case "update_fact" -> {
                Map<String, Object> payload = parsePayload(actionLog.getPayload());
                Long oldFactId = requireLong(payload, "factId");
                WorldFact next = factMapper.selectById(actionLog.getTargetId());
                WorldFact old = factMapper.selectById(oldFactId);
                if (next == null || old == null) {
                    throw new BizException(ResultCode.PARAM_INVALID, "事实版本链不完整，无法撤销");
                }
                Instant now = Instant.now();
                // 回退 supersede 链：新事实封口、旧事实复活；两行历史均保留（红线：不破坏可追溯性）
                next.setStatus("superseded");
                next.setValidUntil(now);
                next.setUpdatedAt(now);
                old.setStatus("active");
                old.setValidUntil(null);
                old.setUpdatedAt(now);
                factMapper.updateById(next);
                factMapper.updateById(old);
                log.info("Agent 动作撤销成功: runId={}, logId={}, 事实回退 {} → {}",
                        runId, logId, next.getId(), old.getId());
            }
            default -> throw new BizException(ResultCode.PARAM_INVALID,
                    "该动作类型暂不支持撤销: " + actionLog.getActionType());
        }
        actionLog.setPayload(AgentAuditSupport.write(actionLog.getPayload(), Map.of(
                "revokedAt", Instant.now().toString(),
                "revokedBy", String.valueOf(userId))));
        markResult(actionLog, "reverted");
    }

    private EventCreateRequest toEventRequest(Map<String, Object> payload) {
        Instant occurredAt = null;
        if (payload.get("occurredAt") != null) {
            // 复用规则层的容错日期解析（兼容 yyyy-MM-dd、ISO 带秒/省略秒等多种口径）
            occurredAt = com.nexus.ai.risk.RiskEvaluationContext
                    .parseInstant(String.valueOf(payload.get("occurredAt")))
                    .orElseThrow(() -> new BizException(com.nexus.common.result.ResultCode.PARAM_INVALID,
                            "occurredAt 日期格式不合法"));
        }
        Long entityId = payload.get("entityId") == null ? null
                : Long.valueOf(String.valueOf(payload.get("entityId")));
        return new EventCreateRequest(entityId,
                optionalString(payload, "eventType") == null ? "other" : optionalString(payload, "eventType"),
                requireString(payload, "title"),
                optionalString(payload, "description"),
                occurredAt,
                null);
    }

    private TaskCreateRequest toTaskRequest(Map<String, Object> payload) {
        String title = requireString(payload, "title");
        String description = optionalString(payload, "description");
        Integer priority = payload.get("priority") == null ? null
                : Integer.valueOf(String.valueOf(payload.get("priority")));
        LocalDate dueDate = payload.get("dueDate") == null ? null
                : LocalDate.parse(String.valueOf(payload.get("dueDate")));
        // Agent 派生的任务统一 sourceType=agent，保证行动项来源可审计；
        // relatedFactId 为 B 编排器 payload 中的来源事实 id，执行器透传落库（PR #2 review 拍板）
        return new TaskCreateRequest(title, description, priority, dueDate, "agent", null,
                payload.get("relatedFactId") == null ? null
                        : Long.valueOf(String.valueOf(payload.get("relatedFactId"))));
    }

    private Map<String, Object> parsePayload(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(payloadJson, new TypeReference<>() {
            });
        } catch (Exception e) {
            throw new BizException(com.nexus.common.result.ResultCode.PARAM_INVALID, "动作 payload 不是合法 JSON");
        }
    }

    private Long requireLong(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        if (value == null) {
            throw new BizException(com.nexus.common.result.ResultCode.PARAM_INVALID, "payload 缺少 " + key);
        }
        return Long.valueOf(String.valueOf(value));
    }

    private String requireString(Map<String, Object> payload, String key) {
        String value = optionalString(payload, key);
        if (value == null || value.isBlank()) {
            throw new BizException(com.nexus.common.result.ResultCode.PARAM_INVALID, "payload 缺少 " + key);
        }
        return value;
    }

    private String optionalString(Map<String, Object> payload, String key) {
        return payload.get(key) == null ? null : String.valueOf(payload.get(key));
    }

    private void markResult(AgentActionLog actionLog, String result) {
        Instant now = Instant.now();
        actionLog.setResult(result);
        actionLog.setUpdatedAt(now);
        actionLog.setPayload(AgentAuditSupport.write(actionLog.getPayload(), Map.of(
                "executedAt", now.toString(),
                "executionResult", result)));
        logMapper.updateById(actionLog);
    }
}