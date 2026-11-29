package com.nexus.ask.service;

import com.nexus.ask.dto.AskRequest;
import com.nexus.ask.dto.AskResponse;

/**
 * Ask NEXUS 资料问答（最终版冲刺 P0-1）。契约见 docs/final-version-sprint.md 第 1 节。
 * 红线：userId 只能来自服务端 UserContext；回答只基于该用户检索到的证据；无引用不输出结论。
 */
public interface AskService {

    /**
     * @param userId 当前用户（服务端上下文，禁止来自前端）
     * @param request 问题
     * @return 回答与降级标记（degraded=true 表示 MaaS 不可用，已走模板回答）
     */
    AskOutcome ask(Long userId, AskRequest request);

    /**
     * @param response  冻结契约响应体
     * @param degraded  是否降级为模板回答（供响应头 X-Nexus-Ask-Degraded 透出，前端据此渲染降级态）
     */
    record AskOutcome(AskResponse response, boolean degraded) {
    }
}
