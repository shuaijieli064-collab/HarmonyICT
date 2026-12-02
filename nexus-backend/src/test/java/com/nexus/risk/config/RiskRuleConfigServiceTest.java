package com.nexus.risk.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.common.cache.JsonRedisStore;
import com.nexus.risk.entity.RiskRuleConfig;
import com.nexus.risk.mapper.RiskRuleConfigMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 规则配置服务：开关/阈值读取、5 分钟缓存、缺行与读库异常兜底。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RiskRuleConfigServiceTest {

    @Mock
    private RiskRuleConfigMapper mapper;

    @Mock
    private com.nexus.common.cache.JsonRedisStore redisStore;

    private RiskRuleConfigService service;

    @BeforeEach
    void setUp() {
        service = new RiskRuleConfigService(mapper, redisStore, new ObjectMapper());
    }

    private RiskRuleConfig config(String ruleKey, boolean enabled, Integer thresholdDays) {
        RiskRuleConfig config = new RiskRuleConfig();
        config.setRuleKey(ruleKey);
        config.setEnabled(enabled);
        config.setThresholdDays(thresholdDays);
        return config;
    }

    @Test
    void missingRowFallsBackToEnabledDefault() {
        when(mapper.selectList(any())).thenReturn(List.of());

        RiskRuleConfigService.RuleConfig config = service.get("CERT_EXPIRY");

        assertTrue(config.enabled());
        assertEquals(30, config.thresholdOr(30));
        assertTrue(service.isEnabled("DEADLINE"));
    }

    @Test
    void disabledAndThresholdAreReadFromConfig() {
        when(mapper.selectList(any())).thenReturn(List.of(
                config("CERT_EXPIRY", false, 7),
                config("DEADLINE", true, null)));

        assertFalse(service.isEnabled("CERT_EXPIRY"));
        assertTrue(service.isEnabled("DEADLINE"));
        assertEquals(7, service.get("CERT_EXPIRY").thresholdOr(30));
        assertEquals(30, service.get("DEADLINE").thresholdOr(30));
    }

    @Test
    void nullEnabledColumnIsTreatedAsEnabled() {
        RiskRuleConfig nullEnabled = config("CERT_EXPIRY", false, 30);
        nullEnabled.setEnabled(null);
        when(mapper.selectList(any())).thenReturn(List.of(nullEnabled));

        assertTrue(service.isEnabled("CERT_EXPIRY"));
    }

    @Test
    void loadFailureFallsBackToDefaultsInsteadOfBreakingScan() {
        when(mapper.selectList(any())).thenThrow(new RuntimeException("db down"));

        assertTrue(service.isEnabled("CERT_EXPIRY"));
        assertEquals(180, service.get("DATA_STALENESS").thresholdOr(180));
    }

    @Test
    void ttlCacheServesSecondReadWithoutHittingMapper() {
        when(mapper.selectList(any())).thenReturn(List.of(config("CERT_EXPIRY", true, 7)));

        service.loadAll();
        service.loadAll();
        service.get("DEADLINE");

        verify(mapper, times(1)).selectList(any());
    }

    @Test
    void redisHitServesConfigWithoutHittingDb() throws Exception {
        // Redis 存有另一实例直算后双写的配置：CERT_EXPIRY 关闭、窗口 7 天
        Map<String, RiskRuleConfigService.RuleConfig> remote = Map.of(
                "CERT_EXPIRY", new RiskRuleConfigService.RuleConfig("CERT_EXPIRY", false, 7));
        when(redisStore.get("risk-rule-config:all"))
                .thenReturn(new ObjectMapper().writeValueAsString(remote));

        assertFalse(service.isEnabled("CERT_EXPIRY"));
        assertEquals(7, service.get("CERT_EXPIRY").thresholdOr(30));
        verify(mapper, never()).selectList(any());
    }

    @Test
    void redisDeserializationFailureFallsBackToDb() {
        when(redisStore.get("risk-rule-config:all")).thenReturn("{not-valid-json");
        when(mapper.selectList(any())).thenReturn(List.of(config("CERT_EXPIRY", true, 7)));

        assertTrue(service.isEnabled("CERT_EXPIRY"));
        verify(mapper).selectList(any());
    }

    @Test
    void computedConfigIsWrittenThroughToRedis() {
        when(mapper.selectList(any())).thenReturn(List.of(config("CERT_EXPIRY", true, 7)));

        service.loadAll();

        // 直算结果双写 Redis（跨实例共享口径），失败静默不影响主流程
        verify(redisStore).put(org.mockito.ArgumentMatchers.eq("risk-rule-config:all"),
                org.mockito.ArgumentMatchers.contains("CERT_EXPIRY"), any());
    }
}