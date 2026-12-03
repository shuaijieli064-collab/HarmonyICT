package com.nexus.ai.briefing;

import java.util.List;

/**
 * 简报语言组织 Provider（阶段三 B 侧增强）。
 *
 * <p>职责边界：只把规则已给出的结论组织成自然语言摘要，不产生新的风险判断、
 * 不新增日期/金额/事实。模型输出经校验后才返回；不可用或校验不通过时返回 null，
 * 由调用方（A 的 BriefingServiceImpl）回退现有确定性 summary，保证主流程不中断。
 */
public interface BriefingNarrator {

    /** 提示词模板标识，对应 classpath:ai/prompts/briefing-narrate.md */
    String BRIEFING_NARRATE_TEMPLATE = "briefing-narrate";

    /**
     * @param type         daily 或 weekly
     * @param highlights   规则结论列表，非空
     * @param fallbackSummary 调用方已有的确定性摘要，仅供日志对照，不送给模型
     * @return 校验通过的摘要文本；模型不可用/超时/输出违规时返回 null
     */
    String narrate(String type, List<BriefingNarrationHighlight> highlights, String fallbackSummary);
}
