package com.nexus.risk.rule;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.common.cache.JsonRedisStore;
import com.nexus.risk.config.RiskRuleConfigService;
import com.nexus.risk.entity.WorldRisk;
import com.nexus.risk.mapper.WorldRiskFactMapper;
import com.nexus.risk.mapper.WorldRiskMapper;
import com.nexus.risk.mapper.RiskRuleConfigMapper;
import com.nexus.world.entity.WorldFact;
import com.nexus.world.mapper.WorldFactMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * P2-8：风险产生的唯一索引兜底——check-then-act 并发窗口内另一线程已插入同键风险时，
 * insert 撞部分唯一索引抛 DuplicateKeyException，必须静默吞掉（幂等语义），不能让整轮扫描失败。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RiskRuleEngineDuplicateKeyTest {

    @Mock
    private WorldFactMapper factMapper;
    @Mock
    private WorldRiskMapper riskMapper;
    @Mock
    private WorldRiskFactMapper riskFactMapper;
    @Mock
    private RiskRuleConfigMapper ruleConfigMapper;
    @Mock
    private JsonRedisStore redisStore;

    private RiskRuleEngine engine;

    @BeforeEach
    void setUp() {
        engine = new RiskRuleEngine(factMapper, riskMapper, riskFactMapper,
                new RiskRuleConfigService(ruleConfigMapper, redisStore, new ObjectMapper()));
        when(riskMapper.selectCount(any(LambdaQueryWrapper.class))).thenReturn(0L);
        when(factMapper.selectList(any())).thenReturn(List.of(certFact()));
    }

    private WorldFact certFact() {
        WorldFact fact = new WorldFact();
        fact.setId(300L);
        fact.setUserId(1L);
        fact.setSubjectId(100L);
        fact.setPredicate("has_certificate");
        fact.setObjectValue("PMP 证书");
        fact.setValidUntil(Instant.now().plusSeconds(60 * 60 * 24 * 10));
        fact.setCreatedAt(Instant.now());
        fact.setStatus("active");
        return fact;
    }

    @Test
    void duplicateKeyOnInsertIsSwallowedAndSkipsLink() {
        // 并发线程先插入了同 (user, entity, rule_code) 风险：本线程 check-then-act 撞唯一索引
        doThrow(new DuplicateKeyException("duplicate key value violates unique constraint"))
                .when(riskMapper).insert(any(WorldRisk.class));

        assertDoesNotThrow(() -> engine.scanNow(), "唯一索引竞态必须静默吞掉，不能让整轮扫描失败");
        verify(riskMapper).insert(any(WorldRisk.class));
        // 风险未产生，证据关联也不应写入（没有可关联的风险行）
        org.mockito.Mockito.verify(riskFactMapper, org.mockito.Mockito.never())
                .insert(any(com.nexus.risk.entity.WorldRiskFact.class));
    }
}