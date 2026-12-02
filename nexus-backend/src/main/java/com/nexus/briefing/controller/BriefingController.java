package com.nexus.briefing.controller;

import com.nexus.auth.UserContext;
import com.nexus.briefing.dto.BriefingResponse;
import com.nexus.briefing.service.BriefingService;
import com.nexus.common.result.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 主动简报接口（P1-1）。缓存 30 分钟，refresh=true 强制重算。
 */
@RestController
@RequestMapping("/api/v1/briefing")
public class BriefingController {

    private final BriefingService briefingService;

    public BriefingController(BriefingService briefingService) {
        this.briefingService = briefingService;
    }

    @GetMapping
    public Result<BriefingResponse> briefing(
            @RequestParam(defaultValue = "daily") String type,
            @RequestParam(defaultValue = "false") boolean refresh) {
        return Result.ok(briefingService.briefing(UserContext.get(), type, refresh));
    }
}