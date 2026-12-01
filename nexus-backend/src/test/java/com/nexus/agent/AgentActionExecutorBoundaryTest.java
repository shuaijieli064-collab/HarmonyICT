package com.nexus.agent;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.agent.entity.AgentActionLog;
import com.nexus.agent.mapper.AgentActionLogMapper;
import com.nexus.agent.service.impl.AgentActionExecutor;
import com.nexus.agent.util.AgentAuditSupport;
import com.nexus.task.dto.TaskResponse;
import com.nexus.task.service.TaskService;
import com.nexus.world.dto.FactResponse;
import com.nexus.world.entity.WorldFact;
import com.nexus.world.mapper.WorldFactMapper;
import com.nexus.world.service.WorldEventService;
import com.nexus.world.service.WorldFactService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 执行路径边界：未授权不执行、高危动作在执行前被拦截且失败原因可追溯。
 * P1-2 Agent 闭环：抢占式幂等（并发授权不重复执行）、before/after 审计、撤销回退。
 */
class AgentActionExecutorBoundaryTest {

    private static final long USER_ID = 5L;
    private static final long RUN_ID = 9L;

    @BeforeAll
    static void initTableInfo() {
        // LambdaUpdateWrapper 解析 AgentActionLog 字段需要实体元数据（同 AgentAuditAndLogsTest 口径）
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, AgentActionLog.class);
    }

    private AgentActionLogMapper logMapper;
    private TaskService taskService;
    private WorldFactService factService;
    private WorldFactMapper factMapper;
    private WorldEventService eventService;

    private AgentActionExecutor executor() {
        logMapper = mock(AgentActionLogMapper.class);
        taskService = mock(TaskService.class);
        factService = mock(WorldFactService.class);
        factMapper = mock(WorldFactMapper.class);
        eventService = mock(WorldEventService.class);
        return new AgentActionExecutor(logMapper, taskService, factService, factMapper,
                eventService, new ObjectMapper());
    }

    private AgentActionLog log(String actionType, String result, String payload) {
        AgentActionLog log = new AgentActionLog();
        log.setId(1L);
        log.setUserId(USER_ID);
        log.setRunId(RUN_ID);
        log.setActionType(actionType);
        log.setLevel("L2");
        log.setAuthorized(true);
        log.setResult(result);
        log.setPayload(payload);
        log.setCreatedAt(Instant.now());
        log.setUpdatedAt(Instant.now());
        return log;
    }

    private Map<String, Object> auditOf(AgentActionLog log) {
        // 审计字段在 payload 顶层 audit 嵌套段内（AgentAuditSupport 的零变更方案口径）
        @SuppressWarnings("unchecked")
        Map<String, Object> audit = (Map<String, Object>) AgentAuditSupport.parseMap(log.getPayload()).get("audit");
        return audit == null ? Map.of() : audit;
    }

    @Test
    void unauthorizedActionIsNeverExecuted() {
        AgentActionExecutor executor = executor();
        // 模拟查询条件生效：执行器只会拿到 authorized=true 的日志
        when(logMapper.selectList(any())).thenReturn(List.of());

        executor.executeAuthorized(USER_ID, RUN_ID);

        verify(taskService, never()).create(any(), any());
        verify(factService, never()).update(any(), any(), any());
    }

    @Test
    void forbiddenActionFailsBeforeAnyBusinessServiceCall() {
        AgentActionExecutor executor = executor();
        AgentActionLog log = log("pay_order", "pending", "{}");
        when(logMapper.selectList(any())).thenReturn(List.of(log));
        // 抢占成功后才进入执行路径
        when(logMapper.update(any(), any())).thenReturn(1);

        int executed = executor.executeAuthorized(USER_ID, RUN_ID);

        assertEquals(0, executed);
        assertEquals("failure", log.getResult());
        Map<String, Object> audit = auditOf(log);
        assertTrue(String.valueOf(audit.get("failureReason")).contains("高风险动作"));
        verify(taskService, never()).create(any(), any());
        verify(factService, never()).update(any(), any(), any());
    }

    @Test
    void lostClaimIsSkippedWithoutExecuting() {
        AgentActionExecutor executor = executor();
        AgentActionLog log = log("create_task", "pending", "{\"title\":\"续费提醒\"}");
        when(logMapper.selectList(any())).thenReturn(List.of(log));
        // 抢占失败（另一并发请求已抢到）：本请求必须跳过，不产生重复任务
        when(logMapper.update(any(), any())).thenReturn(0);

        int executed = executor.executeAuthorized(USER_ID, RUN_ID);

        assertEquals(0, executed);
        assertEquals("pending", log.getResult());
        verify(taskService, never()).create(any(), any());
    }

    @Test
    void wonClaimExecutesExactlyOnce() {
        AgentActionExecutor executor = executor();
        AgentActionLog log = log("create_task", "pending", "{\"title\":\"续费提醒\",\"priority\":2}");
        when(logMapper.selectList(any())).thenReturn(List.of(log));
        when(logMapper.update(any(), any())).thenReturn(1);
        when(taskService.create(eq(USER_ID), any())).thenReturn(
                new TaskResponse(77L, "续费提醒", null, "todo", 2, null, "agent", null, null, null, null));

        int executed = executor.executeAuthorized(USER_ID, RUN_ID);

        assertEquals(1, executed);
        assertEquals("success", log.getResult());
        assertEquals(77L, log.getTargetId());
        verify(taskService, org.mockito.Mockito.times(1)).create(eq(USER_ID), any());
    }

    @Test
    void updateFactWritesBeforeAndAfterAudit() {
        AgentActionExecutor executor = executor();
        AgentActionLog log = log("update_fact", "pending", "{\"factId\":100,\"objectValue\":\"新价格\"}");
        when(logMapper.selectList(any())).thenReturn(List.of(log));
        when(logMapper.update(any(), any())).thenReturn(1);
        FactResponse before = fact(100L, "旧价格");
        FactResponse after = fact(101L, "新价格");
        when(factService.get(USER_ID, 100L)).thenReturn(before);
        when(factService.update(eq(USER_ID), eq(100L), any())).thenReturn(after);

        int executed = executor.executeAuthorized(USER_ID, RUN_ID);

        assertEquals(1, executed);
        assertEquals("success", log.getResult());
        Map<String, Object> audit = auditOf(log);
        assertEquals("旧价格", String.valueOf(audit.get("beforeValue")));
        assertEquals("新价格", String.valueOf(audit.get("afterValue")));
    }

    private FactResponse fact(Long id, String objectValue) {
        return new FactResponse(id, null, "subscription_price", objectValue, null, null, null,
                null, null, BigDecimal.ONE, null, null, "active", "confirmed",
                Instant.now(), Instant.now());
    }

    @Test
    void revertCancelsCreatedTaskAndMarksReverted() {
        AgentActionExecutor executor = executor();
        AgentActionLog log = log("create_task", "success", "{\"title\":\"续费提醒\"}");
        log.setTargetId(77L);
        when(logMapper.selectById(1L)).thenReturn(log);

        executor.revert(USER_ID, RUN_ID, 1L);

        verify(taskService).changeStatus(USER_ID, 77L, "cancelled");
        assertEquals("reverted", log.getResult());
        Map<String, Object> audit = auditOf(log);
        assertEquals("5", String.valueOf(audit.get("revokedBy")));
    }

    @Test
    void revertRestoresSupersededFactChain() {
        AgentActionExecutor executor = executor();
        AgentActionLog log = log("update_fact", "success", "{\"factId\":100,\"objectValue\":\"新价格\"}");
        log.setTargetId(101L);
        when(logMapper.selectById(1L)).thenReturn(log);
        WorldFact next = new WorldFact();
        next.setId(101L);
        next.setStatus("active");
        WorldFact old = new WorldFact();
        old.setId(100L);
        old.setStatus("superseded");
        when(factMapper.selectById(101L)).thenReturn(next);
        when(factMapper.selectById(100L)).thenReturn(old);

        executor.revert(USER_ID, RUN_ID, 1L);

        assertEquals("superseded", next.getStatus());
        assertEquals("active", old.getStatus());
        verify(factMapper).updateById(next);
        verify(factMapper).updateById(old);
        assertEquals("reverted", log.getResult());
        verify(factService, never()).update(any(), any(), any());
    }

    @Test
    void revertRejectsNonSuccessAction() {
        AgentActionExecutor executor = executor();
        AgentActionLog log = log("create_task", "pending", "{}");
        when(logMapper.selectById(1L)).thenReturn(log);

        assertThrows(com.nexus.common.exception.BizException.class,
                () -> executor.revert(USER_ID, RUN_ID, 1L));
        verify(taskService, never()).changeStatus(any(), any(), any());
    }

    @Test
    void revertRejectsForeignUserOrRun() {
        AgentActionExecutor executor = executor();
        AgentActionLog log = log("create_task", "success", "{}");
        log.setUserId(999L);
        when(logMapper.selectById(1L)).thenReturn(log);

        assertThrows(com.nexus.common.exception.BizException.class,
                () -> executor.revert(USER_ID, RUN_ID, 1L));
    }

    @Test
    void revertRejectsUnsupportedActionType() {
        AgentActionExecutor executor = executor();
        AgentActionLog log = log("create_event", "success", "{}");
        log.setTargetId(55L);
        when(logMapper.selectById(1L)).thenReturn(log);

        assertThrows(com.nexus.common.exception.BizException.class,
                () -> executor.revert(USER_ID, RUN_ID, 1L));
        verify(eventService, never()).create(any(), any());
    }
}
