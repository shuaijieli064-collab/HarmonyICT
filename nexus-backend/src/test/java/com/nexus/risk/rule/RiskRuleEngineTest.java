package com.nexus.risk.rule;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.common.cache.JsonRedisStore;
import com.nexus.risk.config.RiskRuleConfigService;
import com.nexus.risk.entity.RiskRuleConfig;
import com.nexus.risk.entity.WorldRisk;
import com.nexus.risk.entity.WorldRiskFact;
import com.nexus.risk.mapper.RiskRuleConfigMapper;
import com.nexus.risk.mapper.WorldRiskFactMapper;
import com.nexus.risk.mapper.WorldRiskMapper;
import com.nexus.world.entity.WorldFact;
import com.nexus.world.mapper.WorldFactMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * P1-6 拍板验证：风险落库后同步写入风险-证据事实关联表（world_risk_facts）。
 * P1-2 规则资产化：CERT_EXPIRY / DATA_STALENESS 的开关与窗口来自 risk_rule_config。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RiskRuleEngineTest {

    @Mock
    private WorldFactMapper factMapper;

    @Mock
    private WorldRiskMapper riskMapper;

    @Mock
    private WorldRiskFactMapper riskFactMapper;

    @Mock
    private RiskRuleConfigMapper ruleConfigMapper;

    @Mock
    private com.nexus.common.cache.JsonRedisStore redisStore;

    private RiskRuleEngine engine;

    @BeforeEach
    void setUp() {
        // 配置表为空时服务走代码默认值兜底（全部启用 + 30/180 天窗口）；Redis mock 降级返回 null（走内存/直算路径）
        engine = new RiskRuleEngine(factMapper, riskMapper, riskFactMapper,
                new RiskRuleConfigService(ruleConfigMapper, redisStore, new ObjectMapper()));
        doAnswer(invocation -> {
            invocation.getArgument(0, WorldRisk.class).setId(8001L);
            return 1;
        }).when(riskMapper).insert(any(WorldRisk.class));
        when(riskMapper.selectCount(any())).thenReturn(0L);
        when(riskFactMapper.insert(any(WorldRiskFact.class))).thenReturn(1);
    }

    private RiskRuleConfig config(String ruleKey, boolean enabled, Integer thresholdDays) {
        RiskRuleConfig config = new RiskRuleConfig();
        config.setRuleKey(ruleKey);
        config.setEnabled(enabled);
        config.setThresholdDays(thresholdDays);
        return config;
    }

    private WorldFact certFactExpiringInDays(long days) {
        WorldFact fact = new WorldFact();
        fact.setId(300L);
        fact.setUserId(1L);
        fact.setSubjectId(100L);
        fact.setPredicate("has_certificate");
        fact.setObjectValue("PMP 证书");
        fact.setValidUntil(Instant.now().plusSeconds(java.time.Duration.ofDays(days).toSeconds()));
        fact.setCreatedAt(Instant.now());
        fact.setStatus("active");
        return fact;
    }

    @Test
    void certExpiryRiskWritesEvidenceFactLink() {
        when(factMapper.selectList(any())).thenReturn(List.of(certFactExpiringInDays(10)));

        engine.scanNow();

        ArgumentCaptor<WorldRisk> riskCaptor = ArgumentCaptor.forClass(WorldRisk.class);
        verify(riskMapper).insert(riskCaptor.capture());
        assertEquals("CERT_EXPIRY_30D", riskCaptor.getValue().getRuleCode());

        verify(riskFactMapper).insert(any(WorldRiskFact.class));
        ArgumentCaptor<WorldRiskFact> linkCaptor = ArgumentCaptor.forClass(WorldRiskFact.class);
        verify(riskFactMapper).insert(linkCaptor.capture());
        assertEquals(8001L, linkCaptor.getValue().getRiskId());
        assertEquals(300L, linkCaptor.getValue().getFactId());
    }

    @Test
    void existingRiskSkipsDuplicateAndLink() {
        when(factMapper.selectList(any())).thenReturn(List.of(certFactExpiringInDays(10)));
        when(riskMapper.selectCount(any(LambdaQueryWrapper.class))).thenReturn(1L);

        engine.scanNow();

        verify(riskMapper, org.mockito.Mockito.never()).insert(any(WorldRisk.class));
        verify(riskFactMapper, org.mockito.Mockito.never()).insert(any(WorldRiskFact.class));
    }

    @Test
    void disabledCertRuleProducesNoRisk() {
        when(ruleConfigMapper.selectList(any())).thenReturn(List.of(config("CERT_EXPIRY", false, 30)));
        when(factMapper.selectList(any())).thenReturn(List.of(certFactExpiringInDays(10)));

        engine.scanNow();

        verify(riskMapper, never()).insert(any(WorldRisk.class));
    }

    @Test
    void certWindowShrinksToConfiguredThreshold() {
        // 配置窗口 7 天：10 天后到期的证书（默认 30 天窗口会产生风险）不再产生
        when(ruleConfigMapper.selectList(any())).thenReturn(List.of(config("CERT_EXPIRY", true, 7)));
        when(factMapper.selectList(any())).thenReturn(List.of(certFactExpiringInDays(10)));

        engine.scanNow();

        verify(riskMapper, never()).insert(any(WorldRisk.class));
    }

    @Test
    void staleDataRuleDisabledProducesNoRisk() {
        when(ruleConfigMapper.selectList(any())).thenReturn(List.of(config("DATA_STALENESS", false, 180)));
        WorldFact stale = new WorldFact();
        stale.setId(301L);
        stale.setUserId(1L);
        stale.setPredicate("note_content");
        stale.setCreatedAt(Instant.now().minusSeconds(java.time.Duration.ofDays(200).toSeconds()));
        stale.setStatus("active");
        when(factMapper.selectList(any())).thenReturn(List.of(stale));

        engine.scanNow();

        verify(riskMapper, never()).insert(any(WorldRisk.class));
    }
}