package com.nexus.ai.risk;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.nexus.ai.dto.EventSnapshot;
import com.nexus.ai.dto.FactSnapshot;

/**
 * 规则评估上下文：封装事实/事件快照与基准时间，统一日期解析与等级判定。
 * 为什么把日期处理集中：世界模型里的日期可能来自日期、ISO 时间、带时区时间，
 * 规则层必须先归一才能算剩余天数，避免各规则各写一套造成口径不一致。
 * P1-2 规则资产化：携带规则族开关与阈值窗口（来自 risk_rule_config），
 * 规则层经此读取，保持规则类纯函数、可脱离配置直接测试。
 */
public final class RiskEvaluationContext {

    private static final DateTimeFormatter SPACE_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final List<FactSnapshot> facts;
    private final List<EventSnapshot> events;
    private final Instant analysisAt;
    private final Map<String, Integer> thresholdsByKey;
    private final Set<String> disabledKeys;

    public RiskEvaluationContext(List<FactSnapshot> facts, List<EventSnapshot> events, Instant analysisAt) {
        this(facts, events, analysisAt, Map.of(), Set.of());
    }

    public RiskEvaluationContext(List<FactSnapshot> facts, List<EventSnapshot> events, Instant analysisAt,
                                 Map<String, Integer> thresholdsByKey, Set<String> disabledKeys) {
        this.facts = facts == null ? List.of() : facts;
        this.events = events == null ? List.of() : events;
        this.analysisAt = analysisAt == null ? Instant.now() : analysisAt;
        this.thresholdsByKey = thresholdsByKey == null ? Map.of() : thresholdsByKey;
        this.disabledKeys = disabledKeys == null ? Set.of() : disabledKeys;
    }

    public List<FactSnapshot> facts() {
        return facts;
    }

    public List<EventSnapshot> events() {
        return events;
    }

    public Instant analysisAt() {
        return analysisAt;
    }

    /** 规则族是否启用（未配置或无配置来源时视为启用） */
    public boolean isEnabled(String ruleKey) {
        return !disabledKeys.contains(ruleKey);
    }

    /** 规则族窗口天数；未配置时回退到调用方默认值 */
    public int thresholdFor(String ruleKey, int fallback) {
        Integer threshold = thresholdsByKey.get(ruleKey);
        return threshold == null ? fallback : threshold;
    }

    /** 事实是否仍在有效期内；validUntil 为空表示当前有效。 */
    public boolean isActive(FactSnapshot fact) {
        return fact.validUntil() == null || fact.validUntil().isAfter(analysisAt);
    }

    /** 到期时间优先取 validUntil，其次解析 objectValue。 */
    public Optional<Instant> dueOf(FactSnapshot fact) {
        if (fact.validUntil() != null) {
            return Optional.of(fact.validUntil());
        }
        return parseInstant(fact.objectValue());
    }

    public static Optional<Instant> parseInstant(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String text = value.trim();
        try {
            return Optional.of(Instant.parse(text));
        } catch (Exception ignored) {
            // 继续尝试其他格式
        }
        try {
            return Optional.of(OffsetDateTime.parse(text).toInstant());
        } catch (Exception ignored) {
            // 继续尝试其他格式
        }
        try {
            return Optional.of(LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant());
        } catch (Exception ignored) {
            // 继续尝试其他格式
        }
        try {
            return Optional.of(LocalDateTime.parse(text).toInstant(ZoneOffset.UTC));
        } catch (Exception ignored) {
            // 继续尝试其他格式
        }
        try {
            return Optional.of(LocalDateTime.parse(text, SPACE_DATE_TIME).toInstant(ZoneOffset.UTC));
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    /** 剩余天数向下取整；当天到期为 0，已过期为负数。 */
    public static long daysUntil(Instant analysisAt, Instant due) {
        return Duration.between(analysisAt, due).toDays();
    }

    /** 30 天内 low、7 天内 medium、1 天内 high；超过 30 天不产生风险。 */
    public static String levelForDays(long days) {
        if (days < 0) {
            return null;
        }
        if (days <= 1) {
            return "high";
        }
        if (days <= 7) {
            return "medium";
        }
        if (days <= 30) {
            return "low";
        }
        return null;
    }

    /** 按规则族配置窗口分级：1 天内 high、7 天内 medium、窗口内 low、超出不产生风险。 */
    public String levelForWindow(String ruleKey, long days, int fallback) {
        if (days < 0) {
            return null;
        }
        if (days <= 1) {
            return "high";
        }
        if (days <= 7) {
            return "medium";
        }
        if (days <= thresholdFor(ruleKey, fallback)) {
            return "low";
        }
        return null;
    }

    public static String ruleSuffix(long days) {
        if (days <= 1) {
            return "1D";
        }
        if (days <= 7) {
            return "7D";
        }
        return "30D";
    }

    /** rule_code 后缀随配置窗口变化：窗口改为 60 天时产出 _60D，保证 code 可追溯真实窗口。 */
    public String ruleSuffixFor(String ruleKey, long days, int fallback) {
        if (days <= 1) {
            return "1D";
        }
        if (days <= 7) {
            return "7D";
        }
        return thresholdFor(ruleKey, fallback) + "D";
    }

    public static String formatDate(Instant instant) {
        return instant.atZone(ZoneOffset.UTC).toLocalDate().toString();
    }
}