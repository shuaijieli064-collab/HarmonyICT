package com.nexus.risk.config;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.common.cache.JsonRedisStore;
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
 * 读取 risk_rule_config 并按规则族键提供开关/阈值；两级缓存：
 * 内存 TtlCache（5 分钟，最快路径）→ Redis JsonRedisStore（跨实例共享，D10 云端收口）→ 直算。
 * 改配置表后最多 5 分钟生效（满足"改阈值不发版"）。
 * 兜底：Redis 不可用走内存降级，配置缺失或读库异常按代码默认值（开启 + 各规则自带的窗口天数），空表不影响现有行为。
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
    private static final String REDIS_KEY = "risk-rule-config:all";
    private static final TypeReference<HashMap<String, RuleConfig>> REDIS_TYPE =
            new TypeReference<>() {
            };

    private final RiskRuleConfigMapper mapper;
    private final JsonRedisStore redisStore;
    private final ObjectMapper objectMapper;
    private final TtlCache<Map<String, RuleConfig>> cache = new TtlCache<>(CACHE_TTL);

    public RiskRuleConfigService(RiskRuleConfigMapper mapper, JsonRedisStore redisStore,
                                 ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.redisStore = redisStore;
        this.objectMapper = objectMapper;
    }

    /** 全量配置（内存缓存 → Redis → 直算三级）；读取异常时返回空 map（调用方走默认值兜底） */
    public Map<String, RuleConfig> loadAll() {
        Map<String, RuleConfig> cached = cache.get("all");
        if (cached != null) {
            return cached;
        }
        Map<String, RuleConfig> loaded = loadFromRedis();
        if (loaded == null) {
            loaded = loadFromDb();
        }
        cache.put("all", Map.copyOf(loaded));
        return loadAll();
    }

    /** Redis 中层：命中反序列化；未命中/不可用/解析失败返回 null 触发直算 */
    private Map<String, RuleConfig> loadFromRedis() {
        String json = redisStore.get(REDIS_KEY);
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, REDIS_TYPE);
        } catch (Exception e) {
            log.warn("Redis 规则配置反序列化失败，降级直算: {}", e.getMessage());
            return null;
        }
    }

    private Map<String, RuleConfig> loadFromDb() {
        Map<String, RuleConfig> loaded = new HashMap<>();
        try {
            for (RiskRuleConfig config : mapper.selectList(null)) {
                loaded.put(config.getRuleKey(), new RuleConfig(config.getRuleKey(),
                        !Boolean.FALSE.equals(config.getEnabled()), config.getThresholdDays()));
            }
        } catch (RuntimeException e) {
            log.warn("读取风险规则配置失败，按默认值兜底: {}", e.getMessage());
        }
        writeThrough(loaded);
        return loaded;
    }

    /** 直算结果双写 Redis（失败静默，内存层已兜底） */
    private void writeThrough(Map<String, RuleConfig> loaded) {
        try {
            redisStore.put(REDIS_KEY, objectMapper.writeValueAsString(loaded), CACHE_TTL);
        } catch (Exception e) {
            log.debug("规则配置 Redis 双写失败（内存层兜底）: {}", e.getMessage());
        }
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