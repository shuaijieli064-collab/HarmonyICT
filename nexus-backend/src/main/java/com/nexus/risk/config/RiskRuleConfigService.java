package com.nexus.risk.config;

import com.nexus.common.cache.TtlCache;
import com.nexus.risk.entity.RiskRuleConfig;
import com.nexus.risk.mapper.RiskRuleConfigMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * 风险规则配置服务（P1-2 规则资产化）。
 * 读取 risk_rule_config 并按规则族键提供开关/阈值；TTL 缓存（5 分钟）避免每次评估查库，
 * 改配置表后最多 5 分钟生效（满足"改阈值不发版"）。云端 D10 收口可替换为 Redis 实现。
 * 兜底：配置缺失或读取异常时按代码默认值（开启 + 各规则自带的窗口天数），空表不影响现有行为。
 */
@Service
public class RiskRuleConfigService {

    private static final Logger log = LoggerFactory.getLogger(RiskRuleConfigService.class);

    /** 单条规则快照：enabled 开关 + thresholdDays 窗口（可空） */
    public record RuleConfig(String ruleKey, boolean enabled, Integer thresholdDays) {

        public int thresholdOr(int fallback) {
            return thresholdDays == null ? fallback : thresholdDays;
        }

        static RuleConfig fallback(String ruleKey) {
            return new RuleConfig(ruleKey, true, null);
        }
    }

    private static final Duration CACHE_TTL = Duration.ofMinutes(5);

    private final RiskRuleConfigMapper mapper;
    private final TtlCache<Map<String, RuleConfig>> cache = new TtlCache<>(CACHE_TTL);

    public RiskRuleConfigService(RiskRuleConfigMapper mapper) {
        this.mapper = mapper;
    }

    /** 全量配置（缓存内读取）；读取异常时返回空 map（调用方走默认值兜底） */
    public Map<String, RuleConfig> loadAll() {
        Map<String, RuleConfig> cached = cache.get("all");
        if (cached != null) {
            return cached;
        }
        Map<String, RuleConfig> loaded = new HashMap<>();
        try {
            for (RiskRuleConfig config : mapper.selectList(null)) {
                loaded.put(config.getRuleKey(), new RuleConfig(config.getRuleKey(),
                        !Boolean.FALSE.equals(config.getEnabled()), config.getThresholdDays()));
            }
        } catch (RuntimeException e) {
            log.warn("读取风险规则配置失败，按默认值兜底：{}", e.getMessage());
        }
        cache.put("all", Map.copyOf(loaded));
        return loadAll();
    }

    /** 单条规则配置；缺行返回"开启 + 无阈值覆盖"兜底 */
    public RuleConfig get(String ruleKey) {
        RuleConfig config = loadAll().get(ruleKey);
        return config == null ? RuleConfig.fallback(ruleKey) : config;
    }

    /** 规则是否启用（缺配置视为启用） */
    public boolean isEnabled(String ruleKey) {
        return get(ruleKey).enabled();
    }
}