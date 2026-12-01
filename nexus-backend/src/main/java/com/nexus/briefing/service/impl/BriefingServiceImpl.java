package com.nexus.briefing.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.briefing.dto.BriefingEvidence;
import com.nexus.briefing.dto.BriefingHighlight;
import com.nexus.briefing.dto.BriefingResponse;
import com.nexus.briefing.service.BriefingService;
import com.nexus.common.cache.JsonRedisStore;
import com.nexus.common.cache.TtlCache;
import com.nexus.common.exception.BizException;
import com.nexus.common.result.ResultCode;
import com.nexus.risk.entity.WorldRisk;
import com.nexus.risk.entity.WorldRiskFact;
import com.nexus.risk.mapper.WorldRiskFactMapper;
import com.nexus.risk.mapper.WorldRiskMapper;
import com.nexus.task.entity.Task;
import com.nexus.task.mapper.TaskMapper;
import com.nexus.world.entity.WorldFact;
import com.nexus.world.mapper.WorldFactMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 简报聚合实现：数据全部来自规则命中（world_risks）、任务截止（tasks）、
 * 即将到期事实（world_facts.valid_until），模板生成 summary。
 * 结论一律带 rule_code 回指；MaaS 语言组织（成员 B）后续在模板层替换，结论不经过模型。
 * 缓存两级：内存 TtlCache（30 分钟，最快路径）→ Redis（D10 收口，跨实例共享）→ 直算；
 * refresh=true 强制重算（内存与 Redis 同步失效）。Redis 不可用时静默降级内存。
 */
@Service
public class BriefingServiceImpl implements BriefingService {

    private static final Logger log = LoggerFactory.getLogger(BriefingServiceImpl.class);

    private static final int HIGHLIGHT_LIMIT = 5;
    private static final List<String> LEVEL_ORDER = List.of("high", "medium", "low");
    private static final String CACHE_KEY_PREFIX = "briefing:";
    private static final Duration CACHE_TTL = Duration.ofMinutes(30);
    private static final String REDIS_KEY_PREFIX = "briefing:";
    private static final String RULE_SUBSCRIPTION_EXPIRY = "SUBSCRIPTION_EXPIRY_7D";
    private static final String RULE_WARRANTY_EXPIRY = "WARRANTY_EXPIRY_30D";

    private final WorldRiskMapper riskMapper;
    private final WorldRiskFactMapper riskFactMapper;
    private final WorldFactMapper factMapper;
    private final TaskMapper taskMapper;
    private final TtlCache<BriefingResponse> cache;
    private final JsonRedisStore redisStore;
    private final ObjectMapper objectMapper;

    public BriefingServiceImpl(WorldRiskMapper riskMapper, WorldRiskFactMapper riskFactMapper,
                               WorldFactMapper factMapper, TaskMapper taskMapper,
                               TtlCache<BriefingResponse> cache, JsonRedisStore redisStore,
                               ObjectMapper objectMapper) {
        this.riskMapper = riskMapper;
        this.riskFactMapper = riskFactMapper;
        this.factMapper = factMapper;
        this.taskMapper = taskMapper;
        this.cache = cache;
        this.redisStore = redisStore;
        this.objectMapper = objectMapper;
    }

    @Override
    public BriefingResponse briefing(Long userId, String type, boolean refresh) {
        if (!"daily".equals(type) && !"weekly".equals(type)) {
            throw new BizException(ResultCode.PARAM_INVALID, "type 仅支持 daily 或 weekly");
        }
        String key = CACHE_KEY_PREFIX + userId + ":" + type;
        String redisKey = REDIS_KEY_PREFIX + userId + ":" + type;
        if (!refresh) {
            BriefingResponse cached = cache.get(key);
            if (cached != null) {
                return cached;
            }
            BriefingResponse fromRedis = readFromRedis(redisKey);
            if (fromRedis != null) {
                // Redis 命中回填内存层（跨实例共享与最快路径兼顾）
                cache.put(key, fromRedis);
                return fromRedis;
            }
        }
        cache.evict(key);
        redisStore.evict(redisKey);
        BriefingResponse response = compose(userId, type);
        cache.put(key, response);
        writeThrough(redisKey, response);
        return response;
    }

    /** Redis 中层：命中反序列化；未命中/不可用/解析失败返回 null 触发重算 */
    private BriefingResponse readFromRedis(String redisKey) {
        String json = redisStore.get(redisKey);
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, BriefingResponse.class);
        } catch (Exception e) {
            log.warn("Redis 简报反序列化失败，降级重算: {}", e.getMessage());
            return null;
        }
    }

    /** 重算结果双写 Redis（失败静默，内存层已兜底） */
    private void writeThrough(String redisKey, BriefingResponse response) {
        try {
            redisStore.put(redisKey, objectMapper.writeValueAsString(response), CACHE_TTL);
        } catch (Exception e) {
            log.debug("简报 Redis 双写失败（内存层兜底）: {}", e.getMessage());
        }
    }

    private BriefingResponse compose(Long userId, String type) {
        boolean weekly = "weekly".equals(type);
        LocalDate today = LocalDate.now();
        LocalDate dueDateCeiling = weekly ? today.plusDays(7) : today;
        Instant factWindowEnd = Instant.now().plus(weekly ? 30 : 7, java.time.temporal.ChronoUnit.DAYS);

        List<BriefingHighlight> highlights = new ArrayList<>();

        // 1) 未解决风险（规则结论，rule_code 可追溯），高等级优先
        List<WorldRisk> risks = riskMapper.selectList(new LambdaQueryWrapper<WorldRisk>()
                .eq(WorldRisk::getUserId, userId)
                .ne(WorldRisk::getStatus, "resolved"));
        List<WorldRisk> topRisks = risks.stream()
                .sorted(Comparator
                        .comparingInt((WorldRisk risk) -> LEVEL_ORDER.indexOf(risk.getLevel()))
                        .thenComparing(risk -> risk.getCreatedAt() == null ? Instant.EPOCH : risk.getCreatedAt(),
                                Comparator.reverseOrder()))
                .limit(HIGHLIGHT_LIMIT)
                .toList();
        Set<String> riskCoverage = new LinkedHashSet<>();
        for (WorldRisk risk : topRisks) {
            riskCoverage.add(risk.getEntityId() + "|" + risk.getRuleCode());
            highlights.add(new BriefingHighlight(risk.getRuleCode(), risk.getLevel(), risk.getTitle(),
                    risk.getDescription(), loadEvidence(risk)));
        }

        // 2) 任务截止（逾期最优先）：due_date <= 窗口上限且未完成
        List<Task> dueTasks = taskMapper.selectList(new LambdaQueryWrapper<Task>()
                .eq(Task::getUserId, userId)
                .in(Task::getStatus, List.of("todo", "in_progress"))
                .le(Task::getDueDate, dueDateCeiling)
                .orderByAsc(Task::getDueDate));
        long overdue = 0;
        for (Task task : dueTasks) {
            if (task.getDueDate() == null) {
                continue;
            }
            String ruleCode;
            if (task.getDueDate().isBefore(today)) {
                ruleCode = "TASK_OVERDUE";
                overdue++;
            } else if (task.getDueDate().isEqual(today)) {
                ruleCode = "TASK_DUE_TODAY";
            } else {
                ruleCode = "TASK_DUE_7D";
            }
            highlights.add(new BriefingHighlight(ruleCode, "TASK_OVERDUE".equals(ruleCode) ? "high" : "medium",
                    "任务「" + task.getTitle() + "」" + ("TASK_OVERDUE".equals(ruleCode) ? "已逾期" : "临近截止")
                            + "（截止 " + task.getDueDate() + "）",
                    "任务截止日为 " + task.getDueDate() + "，请尽快处理或调整计划。", List.of()));
        }

        // 3) 即将到期事实：active 且 valid_until 落在窗口内；与已有未解决风险重复的跳过
        List<WorldFact> expiringFacts = factMapper.selectList(new LambdaQueryWrapper<WorldFact>()
                .eq(WorldFact::getUserId, userId)
                .eq(WorldFact::getStatus, "active")
                .isNotNull(WorldFact::getValidUntil)
                .le(WorldFact::getValidUntil, factWindowEnd));
        Set<String> seenFactRule = new LinkedHashSet<>();
        long expiring = 0;
        for (WorldFact fact : expiringFacts) {
            String ruleCode = expiryRuleCode(fact.getPredicate());
            if (ruleCode == null) {
                continue;
            }
            String coverageKey = fact.getSubjectId() + "|" + ruleCode;
            if (riskCoverage.contains(coverageKey) || !seenFactRule.add(coverageKey)) {
                continue;
            }
            expiring++;
            highlights.add(new BriefingHighlight(ruleCode, "medium",
                    "「" + fact.getObjectValue() + "」的 " + fact.getPredicate() + " 将于 "
                            + fact.getValidUntil() + " 到期",
                    "到期日 " + fact.getValidUntil() + "，建议提前安排续期或退订。", List.of(new BriefingEvidence(
                            fact.getId(), fact.getPredicate() + "=" + firstNonBlank(fact.getNormalizedValue(),
                            fact.getObjectValue())))));
        }

        return new BriefingResponse(type, Instant.now().toString(), summary(type, highlights, overdue, expiring),
                highlights);
    }

    /** 风险证据：world_risk_facts 反查事实，保证每条风险高亮可点开证据 */
    private List<BriefingEvidence> loadEvidence(WorldRisk risk) {
        List<WorldRiskFact> links = riskFactMapper.selectList(new LambdaQueryWrapper<WorldRiskFact>()
                .eq(WorldRiskFact::getRiskId, risk.getId()));
        if (links.isEmpty()) {
            return List.of();
        }
        List<Long> factIds = links.stream().map(WorldRiskFact::getFactId).distinct().toList();
        List<WorldFact> facts = factMapper.selectBatchIds(factIds);
        return facts.stream()
                .map(fact -> new BriefingEvidence(fact.getId(),
                        fact.getPredicate() + "=" + firstNonBlank(fact.getNormalizedValue(), fact.getObjectValue())))
                .toList();
    }

    private static String expiryRuleCode(String predicate) {
        if (predicate == null) {
            return null;
        }
        String lower = predicate.toLowerCase();
        if (lower.contains("subscription")) {
            return RULE_SUBSCRIPTION_EXPIRY;
        }
        if (lower.contains("warranty")) {
            return RULE_WARRANTY_EXPIRY;
        }
        return null;
    }

    private static String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary;
        }
        return fallback == null ? "" : fallback;
    }

    private static String summary(String type, List<BriefingHighlight> highlights, long overdue, long expiring) {
        if (highlights.isEmpty()) {
            return "weekly".equals(type) ? "未来一周无重大待处理事项，一切正常。" : "今日无待处理事项，一切正常。";
        }
        long high = highlights.stream().filter(item -> "high".equals(item.level())).count();
        long tasks = highlights.stream().filter(item -> item.ruleCode().startsWith("TASK")).count();
        long risks = highlights.size() - tasks - expiring;
        StringBuilder summary = new StringBuilder();
        summary.append("weekly".equals(type) ? "本周" : "今天").append("共有 ").append(highlights.size())
                .append(" 项需要关注");
        if (risks > 0) {
            summary.append("：").append(high).append(" 条高风险，").append(risks).append(" 条风险事项");
        }
        if (tasks > 0) {
            summary.append(risks > 0 ? "，" : "：").append(tasks).append(" 个任务待处理");
            if (overdue > 0) {
                summary.append("（其中 ").append(overdue).append(" 个已逾期）");
            }
        }
        if (expiring > 0) {
            summary.append((risks > 0 || tasks > 0) ? "，" : "：").append(expiring)
                    .append(" 个事项即将到期");
        }
        summary.append("。请优先处理高风险项。");
        return summary.toString();
    }
}