package com.nexus.ai.ask;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.nexus.ai.dto.EvidenceItem;
import com.nexus.ai.dto.ScoredEvidence;

/**
 * Ask NEXUS 证据文本渲染（最终版冲刺 B-1 / A-5）。纯函数，被三处共用：
 * ① ask-answer Prompt 的证据块；② mock 模式的确定性回答；③ MaaS 不可用时的降级模板回答。
 * 每条证据行末尾都带证据编号（[sourceId|factId] 形式），交给 {@link AnswerCitationResolver} 统一转成 [n] 引用。
 */
public final class AskTemplateRenderer {

    public static final String NO_EVIDENCE_ANSWER = "资料中没有找到相关内容。";
    public static final String DEGRADED_ANSWER_PREFIX = "当前为资料摘要模式（模型服务暂不可用），以下内容均直接来自你的资料：";
    public static final String MOCK_ANSWER_PREFIX = "根据你的资料，找到 {count} 条相关记录：";

    private static final int EVIDENCE_CHARS = 300;
    private static final int SNIPPET_CHARS = 120;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    /** 受控谓词 → 中文标签（与 extraction-schema.md 5.2 对齐；未登记的谓词原样展示） */
    private static final Map<String, String> PREDICATE_LABELS = new LinkedHashMap<>();

    static {
        PREDICATE_LABELS.put("name", "名称");
        PREDICATE_LABELS.put("purchased_at", "购买日期");
        PREDICATE_LABELS.put("price", "价格");
        PREDICATE_LABELS.put("currency", "币种");
        PREDICATE_LABELS.put("merchant_name", "商户");
        PREDICATE_LABELS.put("brand", "品牌");
        PREDICATE_LABELS.put("model", "型号");
        PREDICATE_LABELS.put("serial_number", "序列号");
        PREDICATE_LABELS.put("order_id", "订单号");
        PREDICATE_LABELS.put("warranty_period", "保修期");
        PREDICATE_LABELS.put("warranty_until", "保修截止日");
        PREDICATE_LABELS.put("subscription_cycle", "订阅周期");
        PREDICATE_LABELS.put("subscription_start_at", "订阅开始日");
        PREDICATE_LABELS.put("subscription_renewal_at", "下次续费日");
        PREDICATE_LABELS.put("subscription_end_at", "订阅结束日");
        PREDICATE_LABELS.put("subscription_price", "订阅价格");
        PREDICATE_LABELS.put("auto_renew", "自动续费");
        PREDICATE_LABELS.put("goal_target", "目标内容");
        PREDICATE_LABELS.put("goal_deadline", "目标截止日");
        PREDICATE_LABELS.put("course_name", "课程名");
        PREDICATE_LABELS.put("course_schedule", "上课时间");
        PREDICATE_LABELS.put("task_due_at", "任务截止时间");
        PREDICATE_LABELS.put("task_status", "任务状态");
        PREDICATE_LABELS.put("project_deadline", "项目截止日");
        PREDICATE_LABELS.put("location", "地点");
        PREDICATE_LABELS.put("budget_limit", "月度预算");
        // 人工录入的证书类谓词形如 certificate_valid_until（CERT_EXPIRY_30D 规则按 contains("certificate") 识别）
        PREDICATE_LABELS.put("certificate", "证书有效期");
    }

    private AskTemplateRenderer() {
    }

    /** Prompt 里的【证据】块：每条带编号、类型、要点、来源与原文摘录 */
    public static String renderEvidenceBlock(List<ScoredEvidence> evidence) {
        StringBuilder sb = new StringBuilder();
        int index = 0;
        for (ScoredEvidence scored : evidence) {
            EvidenceItem item = scored.item();
            sb.append(++index).append(". ").append(item.label()).append(' ').append(describe(item)).append('\n');
            String excerpt = truncate(item.evidence(), EVIDENCE_CHARS);
            if (excerpt != null && !excerpt.isBlank() && !excerpt.equals(item.snippet())) {
                sb.append("   原文摘录：").append(excerpt).append('\n');
            }
        }
        return sb.toString().strip();
    }

    /** 带证据编号的单行摘要（mock 回答与降级模板共用，行内不再加序号，由 [n] 引用承担定位） */
    public static List<String> renderSummaryLines(List<ScoredEvidence> evidence) {
        List<String> lines = new ArrayList<>();
        for (ScoredEvidence scored : evidence) {
            EvidenceItem item = scored.item();
            lines.add(describe(item) + item.label());
        }
        return lines;
    }

    /** MaaS 不可用时的模板回答：固定开场 + 证据列表，保证演示不白屏 */
    public static String renderDegradedAnswer(List<ScoredEvidence> evidence) {
        return DEGRADED_ANSWER_PREFIX + "\n" + String.join("\n", renderSummaryLines(evidence));
    }

    /** mock 模式确定性回答（无云凭据时验证「模板渲染 → 引用解析」链路，内容全部来自证据） */
    public static String renderMockAnswer(List<ScoredEvidence> evidence) {
        return MOCK_ANSWER_PREFIX.replace("{count}", String.valueOf(evidence.size()))
                + "\n" + String.join("\n", renderSummaryLines(evidence));
    }

    /** 重排 Prompt 的候选块：只给编号 + 一句话摘要，控制 token */
    public static String renderCandidateBlock(List<ScoredEvidence> evidence) {
        StringBuilder sb = new StringBuilder();
        for (ScoredEvidence scored : evidence) {
            EvidenceItem item = scored.item();
            sb.append(item.label()).append(' ').append(truncate(describe(item), SNIPPET_CHARS)).append('\n');
        }
        return sb.toString().strip();
    }

    public static String describe(EvidenceItem item) {
        String source = item.sourceName() == null ? "人工录入" : item.sourceName();
        return switch (item.type()) {
            case EvidenceItem.TYPE_EVENT -> {
                String when = item.occurredAt() == null ? ""
                        : item.occurredAt().atZone(ZoneOffset.UTC).toLocalDate().format(DATE) + "，";
                yield "事件「" + item.snippet() + "」（" + when + "来源：" + source + "）";
            }
            case EvidenceItem.TYPE_CHUNK -> {
                String page = item.page() == null ? "" : "第 " + item.page() + " 页，";
                yield "原文片段（" + page + "来源：" + source + "）：" + truncate(item.snippet(), SNIPPET_CHARS);
            }
            default -> {
                String subject = item.subjectName() == null ? "资料" : "「" + item.subjectName() + "」";
                yield subject + " " + predicateLabel(item.predicate()) + "：" + item.snippet()
                        + "（来源：" + source + "）";
            }
        };
    }

    public static String predicateLabel(String predicate) {
        if (predicate == null || predicate.isBlank()) {
            return "记录";
        }
        String key = predicate.toLowerCase(Locale.ROOT);
        String label = PREDICATE_LABELS.get(key);
        if (label != null) {
            return label;
        }
        // 未登记谓词：按包含关系找最长的已登记键（如 cert_expiry → expiry 无登记则原样返回）
        for (Map.Entry<String, String> entry : PREDICATE_LABELS.entrySet()) {
            if (key.contains(entry.getKey())) {
                return entry.getValue();
            }
        }
        return predicate;
    }

    public static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        String value = text.strip();
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }
}
