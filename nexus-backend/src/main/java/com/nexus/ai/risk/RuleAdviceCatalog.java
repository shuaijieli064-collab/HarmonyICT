package com.nexus.ai.risk;

import java.util.Locale;
import java.util.List;

/**
 * P1-2 规则四件套文案资产（B 侧交付，A 落 SQL）。
 *
 * <p>每条规则族给出两样东西：
 * <ol>
 *   <li>{@code explanationTemplate}：面向用户的口语化解释骨架，只复用规则自身给出的
 *       {@code description} 与 {@code ruleCode}，不新增日期/金额/风险判断；</li>
 *   <li>{@code adviceTemplate}：处置建议，写入 {@code risk_rule_config.advice_template}，
 *       由 {@link RiskExplanationService} 消费，MaaS 不可用时直接回退该文本。</li>
 * </ol>
 * 红线：不得出现买入/卖出等金融操作指令或收益承诺；不得替规则产生风险结论。
 * 本类只提供文案与可复制的 SQL 片段，不读写数据库，也不改 A 的迁移文件。
 */
public final class RuleAdviceCatalog {

    /** 规则族键与 schema.sql 中 10 条 risk_rule_config 种子一一对应 */
    public record RuleAdvice(String ruleKey, String explanationTemplate, String adviceTemplate) {
    }

    public static final List<RuleAdvice> ALL = List.of(
            new RuleAdvice("CERT_EXPIRY",
                    "证书有效期已进入提醒窗口（{{ruleCode}}），{{description}}。",
                    "请核对证书有效期与续期进度；已续期时更新对应事实，简报会随之刷新。"),
            new RuleAdvice("DATA_STALENESS",
                    "这条资料长时间未更新（{{ruleCode}}），{{description}}。",
                    "请确认来源是否仍有效；如有更新材料，重新上传即可刷新事实。"),
            new RuleAdvice("WARRANTY_EXPIRY",
                    "保修期临近结束（{{ruleCode}}），{{description}}。",
                    "请在到期前确认保修范围与凭证；需要延保时先核对设备序列号。"),
            new RuleAdvice("SUBSCRIPTION_EXPIRY",
                    "订阅即将到期或已进入续费窗口（{{ruleCode}}），{{description}}。",
                    "请确认是否继续使用该订阅；若不再使用，请在下一计费周期前取消。"),
            new RuleAdvice("DEADLINE",
                    "任务、目标或项目的截止日进入提醒窗口（{{ruleCode}}），{{description}}。",
                    "请在截止前完成交付；如时间冲突，可在推演页查看延期对预算和风险的影响。"),
            new RuleAdvice("BUDGET_WARNING",
                    "本月订阅支出已接近预算上限（{{ruleCode}}），{{description}}。",
                    "请对照订阅明细确认可取消项，再决定是否调整预算。"),
            new RuleAdvice("BUDGET_OVERSPENT",
                    "本月订阅支出已超过预算上限（{{ruleCode}}），{{description}}。",
                    "请先核对重复订阅与价格冲突项，再用推演页评估取消后的节省额。"),
            new RuleAdvice("DUPLICATE_SUBSCRIPTION",
                    "同一服务出现多份订阅记录（{{ruleCode}}），{{description}}。",
                    "请核对账号与扣费渠道，确认后合并或取消重复订阅。"),
            new RuleAdvice("SCHEDULE_CONFLICT",
                    "同一天或同一时段有多个安排（{{ruleCode}}），{{description}}。",
                    "请核对日程并调整冲突时段中的一项，保留准确时间。"),
            new RuleAdvice("SUBSCRIPTION_PRICE_CONFLICT",
                    "同一服务的价格记录不一致（{{ruleCode}}），{{description}}。",
                    "请核对最新凭证与计费周期，保留准确价格并更新事实。"));

    private RuleAdviceCatalog() {
    }

    public static RuleAdvice byRuleKey(String ruleKey) {
        if (ruleKey == null) {
            return null;
        }
        String key = ruleKey.toUpperCase(Locale.ROOT);
        return ALL.stream().filter(a -> a.ruleKey().equals(key)).findFirst().orElse(null);
    }

    /**
     * 生成供 A 落库的 UPDATE 片段（H2/PG 通用）。文案不含单引号，可直接复制执行；
     * A 可选择合并进 schema.sql / init-postgres.sql / V3 迁移，B 不改这些文件。
     */
    public static String toSqlUpdates() {
        StringBuilder sql = new StringBuilder();
        for (RuleAdvice advice : ALL) {
            sql.append("UPDATE risk_rule_config SET advice_template = '")
                    .append(advice.adviceTemplate())
                    .append("' WHERE rule_key = '")
                    .append(advice.ruleKey())
                    .append("';\n");
        }
        return sql.toString();
    }
}
