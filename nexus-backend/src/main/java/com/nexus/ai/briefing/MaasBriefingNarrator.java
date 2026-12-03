package com.nexus.ai.briefing;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.nexus.ai.LlmProvider;
import com.nexus.ai.config.AiProperties;
import com.nexus.ai.dto.LlmRequest;

/**
 * 基于 MaaS 的简报语言组织实现。
 *
 * <p>红线：风险结论只由规则产生。本类只调用 ask/briefing 类提示词做文字组织，
 * 并对模型输出做三重校验：非空、长度上限、引用编号必须来自输入。
 * 任一校验失败返回 null，调用方回退确定性摘要，不打断简报接口。
 */
@Component
@ConditionalOnProperty(prefix = "nexus.ai", name = "mode", havingValue = "real", matchIfMissing = true)
public class MaasBriefingNarrator implements BriefingNarrator {

    private static final Logger log = LoggerFactory.getLogger(MaasBriefingNarrator.class);

    /** 编号形如 [SUBSCRIPTION_EXPIRY_7D]；只做格式提取，内容合法性另校验 */
    private static final Pattern RULE_CODE_TAG = Pattern.compile("\\[([A-Z0-9_]+)\\]");
    private static final int MAX_SUMMARY_LENGTH = 200;
    private static final List<String> FORBIDDEN_PHRASES = List.of("建议买入", "建议卖出", "投资收益", "稳赚");

    private final LlmProvider llmProvider;
    private final AiProperties properties;

    public MaasBriefingNarrator(LlmProvider llmProvider, AiProperties properties) {
        this.llmProvider = llmProvider;
        this.properties = properties;
    }

    @Override
    public String narrate(String type, List<BriefingNarrationHighlight> highlights, String fallbackSummary) {
        if (highlights == null || highlights.isEmpty()) {
            return null;
        }
        if (llmProvider == null || !llmProvider.isAvailable()) {
            log.warn("MaaS 不可用，简报回退确定性摘要 highlights={}", highlights.size());
            return null;
        }

        Set<String> allowedCodes = highlights.stream()
                .map(BriefingNarrationHighlight::ruleCode)
                .filter(code -> code != null && !code.isBlank())
                .map(code -> code.toUpperCase(Locale.ROOT))
                .collect(Collectors.toSet());
        if (allowedCodes.isEmpty()) {
            return null;
        }

        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("type", type == null ? "daily" : type);
        variables.put("highlights", renderHighlights(highlights));
        variables.put("ruleCodes", String.join(", ", allowedCodes));
        // 供 MockLlmProvider 生成确定性摘要；MaaS 模板渲染会忽略该键
        variables.put("narrationHighlights", highlights);

        String content;
        try {
            LlmRequest.LlmResponse response = llmProvider.complete(new LlmRequest(
                    BRIEFING_NARRATE_TEMPLATE, variables, properties.getMaas().getTemperature()));
            content = response == null ? null : response.content();
        } catch (Exception e) {
            // 只记异常类型，不记用户资料与摘要内容
            log.warn("MaaS 简报语言组织失败，回退确定性摘要 reason={}", e.getClass().getSimpleName());
            return null;
        }
        return validated(content, allowedCodes);
    }

    /** 模板变量文本：只含规则已给出的字段，不让模型拿到额外用户数据 */
    private static String renderHighlights(List<BriefingNarrationHighlight> highlights) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < highlights.size(); i++) {
            BriefingNarrationHighlight item = highlights.get(i);
            sb.append(i + 1).append(". [")
                    .append(item.ruleCode() == null ? "" : item.ruleCode())
                    .append("] 等级=")
                    .append(item.level() == null ? "" : item.level())
                    .append("；结论=")
                    .append(item.title() == null ? "" : item.title())
                    .append("；说明=")
                    .append(item.advice() == null ? "" : item.advice())
                    .append('\n');
        }
        return sb.toString();
    }

    /**
     * 校验：摘要非空、不过长、无禁用金融指令，且所有 [CODE] 都必须来自输入规则；
     * 至少标注一个规则编号，保证摘要可回指。
     */
    private static String validated(String content, Set<String> allowedCodes) {
        if (content == null || content.isBlank()) {
            log.warn("MaaS 简报摘要为空，回退确定性摘要");
            return null;
        }
        String text = content.strip();
        if (text.length() > MAX_SUMMARY_LENGTH) {
            log.warn("MaaS 简报摘要超长，回退确定性摘要 length={}", text.length());
            return null;
        }
        for (String phrase : FORBIDDEN_PHRASES) {
            if (text.contains(phrase)) {
                log.warn("MaaS 简报摘要命中禁用措辞，回退确定性摘要");
                return null;
            }
        }
        Matcher matcher = RULE_CODE_TAG.matcher(text);
        boolean traced = false;
        while (matcher.find()) {
            traced = true;
            if (!allowedCodes.contains(matcher.group(1).toUpperCase(Locale.ROOT))) {
                log.warn("MaaS 简报摘要出现输入外的规则编号，回退确定性摘要");
                return null;
            }
        }
        if (!traced) {
            log.warn("MaaS 简报摘要未回指规则编号，回退确定性摘要");
            return null;
        }
        return text;
    }
}
