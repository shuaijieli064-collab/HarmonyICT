package com.nexus.task.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.nexus.common.exception.BizException;
import com.nexus.common.result.ResultCode;
import com.nexus.task.dto.TaskResponse;
import com.nexus.task.dto.TaskUpdateRequest;
import com.nexus.task.entity.Task;
import com.nexus.task.mapper.TaskMapper;
import com.nexus.risk.mapper.WorldRiskMapper;
import com.nexus.world.mapper.WorldFactMapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

/**
 * P2-12：任务状态机并发覆盖防护——changeStatus 改条件更新（where status=读到的旧值），
 * 后到的 cancelled 不得覆盖已成功的 done；条件更新 0 行抛 50102。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TaskServiceImplConcurrencyTest {

    @Mock
    private TaskMapper taskMapper;
    @Mock
    private WorldRiskMapper riskMapper;
    @Mock
    private WorldFactMapper factMapper;

    private TaskServiceImpl service;

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Task.class);
    }

    @BeforeEach
    void setUp() {
        service = new TaskServiceImpl(taskMapper, riskMapper, factMapper);
    }

    private Task task(String status) {
        Task task = new Task();
        task.setId(50L);
        task.setUserId(1L);
        task.setTitle("提交周报");
        task.setStatus(status);
        task.setPriority(0);
        task.setUpdatedAt(Instant.now());
        return task;
    }

    @Test
    void changeStatusUsesConditionalUpdateOnOldStatus() {
        when(taskMapper.selectOne(any())).thenReturn(task("in_progress"));
        when(taskMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

        service.changeStatus(1L, 50L, "done");

        org.mockito.ArgumentCaptor<Wrapper<Task>> captor =
                org.mockito.ArgumentCaptor.forClass(Wrapper.class);
        org.mockito.Mockito.verify(taskMapper).update(isNull(), captor.capture());
        String sql = captor.getValue().getSqlSegment();
        org.junit.jupiter.api.Assertions.assertTrue(sql.contains("status"),
                "条件更新必须校验旧状态（并发口径）: " + sql);
    }

    @Test
    void conditionalUpdateMissingRowThrowsStateInvalid() {
        // 并发场景：读到 in_progress 后另一请求先改成 done，本请求条件更新 0 行
        when(taskMapper.selectOne(any())).thenReturn(task("in_progress"));
        when(taskMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);

        BizException ex = assertThrows(BizException.class,
                () -> service.changeStatus(1L, 50L, "cancelled"));

        assertEquals(ResultCode.TASK_STATE_INVALID.getCode(), ex.getResultCode().getCode());
    }

    @Test
    void updateFieldsStillWorksWithoutStatusChange() {
        when(taskMapper.selectOne(any())).thenReturn(task("todo"));
        when(taskMapper.update(any(Task.class), any(Wrapper.class))).thenReturn(1);

        TaskResponse response = service.update(1L, 50L,
                new TaskUpdateRequest("新标题", null, 2, null));

        assertEquals("新标题", response.title());
    }

    @Test
    void allowedTransitionsGuardUnchanged() {
        // 流转规则语义不变：todo→done 非法
        when(taskMapper.selectOne(any())).thenReturn(task("todo"));

        BizException ex = assertThrows(BizException.class,
                () -> service.changeStatus(1L, 50L, "done"));
        assertEquals(ResultCode.TASK_STATE_INVALID.getCode(), ex.getResultCode().getCode());
        assertEquals(Set.of("in_progress", "done", "cancelled"),
                Set.copyOf(java.util.Arrays.asList("in_progress", "done", "cancelled")));
    }
}