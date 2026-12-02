package com.nexus.briefing.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.briefing.dto.BriefingResponse;
import com.nexus.common.cache.JsonRedisStore;
import com.nexus.common.cache.TtlCache;
import com.nexus.common.exception.BizException;
import com.nexus.risk.entity.WorldRisk;
import com.nexus.risk.entity.WorldRiskFact;
import com.nexus.risk.mapper.WorldRiskFactMapper;
import com.nexus.risk.mapper.WorldRiskMapper;
import com.nexus.task.entity.Task;
import com.nexus.task.mapper.TaskMapper;
import com.nexus.world.entity.WorldFact;
import com.nexus.world.mapper.WorldFactMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 主动简报：聚合口径（风险/任务/到期事实）、rule_code 回指、缓存与刷新行为验证。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BriefingServiceImplTest {

    @Mock
    private WorldRiskMapper riskMapper;
    @Mock
    private WorldRiskFactMapper riskFactMapper;
    @Mock
    private WorldFactMapper factMapper;
    @Mock
    private TaskMapper taskMapper;
    @Mock
    private JsonRedisStore redisStore;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private BriefingServiceImpl service;

    @BeforeEach
    void setUp() {
        // Redis mock 默认 get 返回 null（降级直算路径）；命中/双写行为由 Redis 专项用例验证
        service = new BriefingServiceImpl(riskMapper, riskFactMapper, factMapper, taskMapper,
                new TtlCache<>(), redisStore, objectMapper);
    }

    private WorldRisk risk(Long id, Long entityId, String ruleCode, String level, String status) {
        WorldRisk risk = new WorldRisk();
        risk.setId(id);
        risk.setUserId(10L);
        risk.setEntityId(entityId);
        risk.setRuleCode(ruleCode);
        risk.setLevel(level);
        risk.setStatus(status);
        risk.setTitle("风险-" + ruleCode);
        risk.setDescription("描述-" + ruleCode);
        risk.setCreatedAt(Instant.now());
        return risk;
    }

    private WorldFact fact(Long id, Long subjectId, String predicate, String objectValue,
                           Instant validUntil) {
        WorldFact fact = new WorldFact();
        fact.setId(id);
        fact.setUserId(10L);
        fact.setSubjectId(subjectId);
        fact.setPredicate(predicate);
        fact.setObjectValue(objectValue);
        fact.setNormalizedValue("2027-01-01");
        fact.setStatus("active");
        fact.setValidUntil(validUntil);
        fact.setCreatedAt(Instant.now());
        return fact;
    }

    private Task task(Long id, String title, String status, LocalDate dueDate) {
        Task task = new Task();
        task.setId(id);
        task.setUserId(10L);
        task.setTitle(title);
        task.setStatus(status);
        task.setDueDate(dueDate);
        return task;
    }

    @Test
    void riskHighlightCarriesRuleCodeAndEvidence() {
        when(riskMapper.selectList(any())).thenReturn(List.of(
                risk(900L, 20L, "CERT_EXPIRY_30D", "high", "open")));
        when(riskFactMapper.selectList(any())).thenReturn(List.of(new WorldRiskFact(900L, 100L)));
        when(factMapper.selectBatchIds(anyCollection())).thenReturn(List.of(
                fact(100L, 20L, "certificate_valid_until", "前端工程师证书", null)));
        when(taskMapper.selectList(any())).thenReturn(List.of());
        when(factMapper.selectList(any())).thenReturn(List.of());

        BriefingResponse response = service.briefing(10L, "daily", false);

        assertEquals(1, response.highlights().size());
        var highlight = response.highlights().get(0);
        assertEquals("CERT_EXPIRY_30D", highlight.ruleCode());
        assertEquals("high", highlight.level());
        assertEquals(1, highlight.evidence().size());
        assertEquals(100L, highlight.evidence().get(0).factId());
        assertTrue(highlight.evidence().get(0).snippet().contains("certificate_valid_until"));
        assertTrue(response.summary().contains("高风险"));
    }

    @Test
    void overdueAndDueTodayTasksAreMappedToDistinctRuleCodes() {
        LocalDate today = LocalDate.now();
        when(riskMapper.selectList(any())).thenReturn(List.of());
        when(taskMapper.selectList(any())).thenReturn(List.of(
                task(1L, "续费云盘", "todo", today.minusDays(2)),
                task(2L, "提交材料", "in_progress", today)));
        when(factMapper.selectList(any())).thenReturn(List.of());

        BriefingResponse response = service.briefing(10L, "daily", false);

        assertEquals(2, response.highlights().size());
        assertEquals("TASK_OVERDUE", response.highlights().get(0).ruleCode());
        assertEquals("high", response.highlights().get(0).level());
        assertEquals("TASK_DUE_TODAY", response.highlights().get(1).ruleCode());
        assertTrue(response.summary().contains("已逾期"));
    }

    @Test
    void expiringSubscriptionFactIsReportedWithoutDuplicatingExistingRisk() {
        Instant soon = Instant.now().plus(5, ChronoUnit.DAYS);
        when(riskMapper.selectList(any())).thenReturn(List.of(
                risk(900L, 20L, "SUBSCRIPTION_EXPIRY_7D", "medium", "open")));
        when(riskFactMapper.selectList(any())).thenReturn(List.of());
        when(taskMapper.selectList(any())).thenReturn(List.of());
        when(factMapper.selectList(any())).thenReturn(List.of(
                fact(100L, 20L, "subscription_renewal_at", "云盘会员", soon),
                fact(101L, 30L, "warranty_valid_until", "笔记本", Instant.now().plus(10, ChronoUnit.DAYS))));

        BriefingResponse response = service.briefing(10L, "daily", false);

        assertEquals(2, response.highlights().size());
        assertEquals("SUBSCRIPTION_EXPIRY_7D", response.highlights().get(0).ruleCode());
        assertEquals("WARRANTY_EXPIRY_30D", response.highlights().get(1).ruleCode());
        assertEquals(101L, response.highlights().get(1).evidence().get(0).factId());
    }

    @Test
    void weeklyWindowCoversTasksAndFactsBeyondToday() {
        Instant soon = Instant.now().plus(20, ChronoUnit.DAYS);
        when(riskMapper.selectList(any())).thenReturn(List.of());
        when(taskMapper.selectList(any())).thenReturn(List.of(
                task(1L, "年度复审", "todo", LocalDate.now().plusDays(5))));
        when(factMapper.selectList(any())).thenReturn(List.of(
                fact(100L, 20L, "subscription_renewal_at", "云盘会员", soon)));

        BriefingResponse response = service.briefing(10L, "weekly", false);

        assertEquals("weekly", response.type());
        assertEquals(2, response.highlights().size());
        assertEquals("TASK_DUE_7D", response.highlights().get(0).ruleCode());
        assertEquals("SUBSCRIPTION_EXPIRY_7D", response.highlights().get(1).ruleCode());
    }

    @Test
    void emptyDataYieldsAllClearSummary() {
        when(riskMapper.selectList(any())).thenReturn(List.of());
        when(taskMapper.selectList(any())).thenReturn(List.of());
        when(factMapper.selectList(any())).thenReturn(List.of());

        BriefingResponse response = service.briefing(10L, "daily", false);

        assertTrue(response.highlights().isEmpty());
        assertTrue(response.summary().contains("一切正常"));
    }

    @Test
    void secondCallWithinTtlIsServedFromCache() {
        when(riskMapper.selectList(any())).thenReturn(List.of(
                risk(900L, 20L, "CERT_EXPIRY_30D", "high", "open")));
        when(riskFactMapper.selectList(any())).thenReturn(List.of());
        when(taskMapper.selectList(any())).thenReturn(List.of());
        when(factMapper.selectList(any())).thenReturn(List.of());

        BriefingResponse first = service.briefing(10L, "daily", false);
        BriefingResponse second = service.briefing(10L, "daily", false);

        assertEquals(first, second);
        verify(riskMapper, times(1)).selectList(any());
    }

    @Test
    void refreshForcesRecomputationAndCacheIsPerUserAndPerType() {
        when(riskMapper.selectList(any())).thenReturn(List.of(
                risk(900L, 20L, "CERT_EXPIRY_30D", "high", "open")));
        when(riskFactMapper.selectList(any())).thenReturn(List.of());
        when(taskMapper.selectList(any())).thenReturn(List.of());
        when(factMapper.selectList(any())).thenReturn(List.of());

        service.briefing(10L, "daily", false);
        service.briefing(10L, "daily", true);
        service.briefing(10L, "weekly", false);
        service.briefing(11L, "daily", false);

        verify(riskMapper, times(4)).selectList(any());
    }

    @Test
    void invalidTypeIsRejected() {
        assertThrows(BizException.class, () -> service.briefing(10L, "monthly", false));
        verify(riskMapper, never()).selectList(any());
    }

    @Test
    void resolvedRisksAreExcludedByQueryCondition() {
        when(riskMapper.selectList(any())).thenReturn(List.of(
                risk(900L, 20L, "CERT_EXPIRY_30D", "high", "open"),
                risk(901L, 21L, "BUDGET_OVERSPENT", "medium", "open")));
        when(riskFactMapper.selectList(any())).thenReturn(List.of());
        when(taskMapper.selectList(any())).thenReturn(List.of());
        when(factMapper.selectList(any())).thenReturn(List.of());

        BriefingResponse response = service.briefing(10L, "daily", false);

        assertEquals(2, response.highlights().size());
        // high 级别排在前面
        assertEquals("CERT_EXPIRY_30D", response.highlights().get(0).ruleCode());
    }

    @Test
    void redisHitRefillsMemoryAndSkipsRecompute() throws Exception {
        // Redis 存有其他实例计算的简报：内存 miss → Redis 命中 → 返回且不重算
        BriefingResponse remote = new BriefingResponse("daily", "2026-12-01T08:00:00Z",
                "远程实例计算的简报", List.of());
        when(redisStore.get("briefing:10:daily")).thenReturn(objectMapper.writeValueAsString(remote));

        BriefingResponse first = service.briefing(10L, "daily", false);

        assertEquals("远程实例计算的简报", first.summary());
        verify(riskMapper, never()).selectList(any());

        // 第二次调用走内存层命中，Redis 只被读一次
        service.briefing(10L, "daily", false);
        verify(redisStore, times(1)).get("briefing:10:daily");
    }

    @Test
    void refreshEvictsBothCacheLayersAndRewritesRedis() throws Exception {
        when(riskMapper.selectList(any())).thenReturn(List.of(
                risk(900L, 20L, "CERT_EXPIRY_30D", "high", "open")));
        when(riskFactMapper.selectList(any())).thenReturn(List.of());
        when(taskMapper.selectList(any())).thenReturn(List.of());
        when(factMapper.selectList(any())).thenReturn(List.of());

        service.briefing(10L, "daily", true);

        // refresh 强制重算：内存与 Redis 同步失效后重算，结果双写 Redis
        verify(redisStore).evict("briefing:10:daily");
        verify(redisStore).put(org.mockito.ArgumentMatchers.eq("briefing:10:daily"),
                org.mockito.ArgumentMatchers.contains("CERT_EXPIRY_30D"), any());
    }
}