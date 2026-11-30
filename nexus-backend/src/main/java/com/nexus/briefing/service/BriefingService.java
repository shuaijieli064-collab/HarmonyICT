package com.nexus.briefing.service;

import com.nexus.briefing.dto.BriefingResponse;

/**
 * 主动简报（P1-1）：聚合规则命中 + 任务截止 + 即将到期事实。
 * 红线：结论与 rule_code 由规则给出，模型只做语言组织（模板降级不白屏）。
 */
public interface BriefingService {

    /**
     * @param type    daily | weekly
     * @param refresh true 时忽略缓存强制重算（前端"刷新"按钮）
     */
    BriefingResponse briefing(Long userId, String type, boolean refresh);
}