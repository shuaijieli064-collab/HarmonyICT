package com.nexus.ask.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.nexus.ask.dto.AskRequest;
import com.nexus.ask.dto.AskResponse;
import com.nexus.ask.service.AskService;
import com.nexus.auth.UserContext;
import com.nexus.common.result.Result;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

/**
 * Ask NEXUS 资料问答接口，契约见 docs/final-version-sprint.md 第 1 节（冻结）。
 * 响应体严格为 answer / confidence / citations / retrievedAt 四字段（包在统一 Result 里）；
 * MaaS 降级时响应体不变，仅通过响应头 X-Nexus-Ask-Degraded: true 透出，供前端渲染降级态（不占用契约字段）。
 */
@RestController
@RequestMapping("/api/v1/ask")
public class AskController {

    public static final String DEGRADED_HEADER = "X-Nexus-Ask-Degraded";

    private final AskService askService;

    public AskController(AskService askService) {
        this.askService = askService;
    }

    @PostMapping
    public Result<AskResponse> ask(@Valid @RequestBody AskRequest request, HttpServletResponse response) {
        // user_id 只取服务端上下文，禁止信任前端（规范 2.4）
        AskService.AskOutcome outcome = askService.ask(UserContext.get(), request);
        if (outcome.degraded()) {
            response.setHeader(DEGRADED_HEADER, "true");
        }
        return Result.ok(outcome.response());
    }
}
