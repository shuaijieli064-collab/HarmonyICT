package com.nexus.agent.service;

import com.nexus.agent.dto.RunCreateRequest;
import com.nexus.agent.dto.AgentActionLogResponse;
import com.nexus.agent.dto.RunDetailResponse;
import com.nexus.agent.dto.RunAuthorizeRequest;
import com.nexus.common.result.PageResult;
import com.nexus.agent.dto.AgentRunResponse;

/**
 * Agent 编排服务（A 负责侧）：执行记录管理与 L2 授权控制。
 * 计划产出依赖 com.nexus.ai 的 AgentOrchestratorProvider（B 实现），本服务只落库与控制授权。
 */
public interface AgentRunService {

    /** 发起执行：创建 run 记录（status=running），触发异步编排，立即返回当前快照 */
    AgentRunResponse create(Long userId, RunCreateRequest request);

    /** 分页查询执行记录 */
    PageResult<AgentRunResponse> list(Long userId, String status, int page, int pageSize);

    /** 详情：含操作日志列表 */
    RunDetailResponse get(Long userId, Long id);

    /**
     * V3 执行日志查询：供 Agent Center 时间线按页加载。
     * 严格按 JWT user_id + runId 过滤，level/result 可选；响应含审计字段。
     */
    PageResult<AgentActionLogResponse> listLogs(Long userId, Long runId, String level, String result,
                                                int page, int pageSize);

    /** 触发异步编排（重复触发 running 状态的 run 幂等返回快照；已结束的 run 拒绝） */
    AgentRunResponse execute(Long userId, Long id);

    /**
     * L2 操作授权：approve=true 时 logIds 置 authorized=true；approve=false 置 result=denied。
     * 校验日志归属当前用户与该 run。
     */
    RunDetailResponse authorize(Long userId, Long id, RunAuthorizeRequest request);

    /**
     * 撤销已成功执行的动作（P1-2）：任务/事实回到执行前状态，动作日志置 reverted。
     * 仅 result=success 可撤销；create_event 无软删能力暂不支持（返回参数错误）。
     */
    RunDetailResponse revoke(Long userId, Long id, com.nexus.agent.dto.RevokeRequest request);
}