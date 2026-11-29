package com.nexus.ai.ask;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.nexus.ai.dto.EvidenceItem;
import com.nexus.ai.dto.ScoredEvidence;

/**
 * 回答引用解析：把模型输出里的证据编号（[sourceId|factId] / [sourceId|evt_id] / [sourceId|chk_id]）
 * 统一改写成 [n]，n 为按首次出现顺序对应到 citations 的序号（从 1 起），供前端渲染可点引用。
 *
 * 红线落地：
 * - 只认证据清单内的编号，模型自造的编号一律丢弃；
 * - 输出中没有任何有效引用时返回空 cited，由调用方丢弃该输出改走模板（无引用不输出结论）；
 * - 模型明确回答"资料中没有找到"时不保留任何结论。
 */
public final class AnswerCitationResolver {

    public record ResolvedAnswer(String answer, List<ScoredEvidence> cited) {
        public boolean hasCitations() {
            return !cited.isEmpty();
        }
    }

    /** 证据编号形如 [19位雪花id|evt_19位雪花id]，上限放宽到 80 字符 */
    private static final Pattern MARKER = Pattern.compile("\\[([^\\[\\]\\n]{1,80})]");

    private AnswerCitationResolver() {
    }

    public static ResolvedAnswer resolve(String raw, List<ScoredEvidence> evidence) {
        if (raw == null || raw.isBlank()) {
            return new ResolvedAnswer("", List.of());
        }
        String text = raw.strip();
        if (text.contains("资料中没有找到")) {
            return new ResolvedAnswer(AskTemplateRenderer.NO_EVIDENCE_ANSWER, List.of());
        }
        if (evidence == null || evidence.isEmpty()) {
            return new ResolvedAnswer("", List.of());
        }

        Map<String, ScoredEvidence> byLabel = new LinkedHashMap<>();
        Map<String, ScoredEvidence> byShort = new LinkedHashMap<>();
        for (ScoredEvidence scored : evidence) {
            EvidenceItem item = scored.item();
            // 编号去掉方括号后作为键（正则捕获到的 token 本身不含括号）
            byLabel.putIfAbsent(normalizeKey(item.label().replaceAll("[\\[\\]]", "")), scored);
            switch (item.type()) {
                case EvidenceItem.TYPE_EVENT -> byShort.putIfAbsent("EVT_" + item.id(), scored);
                case EvidenceItem.TYPE_CHUNK -> byShort.putIfAbsent("CHK_" + item.id(), scored);
                default -> byShort.putIfAbsent(String.valueOf(item.id()), scored);
            }
        }

        List<ScoredEvidence> cited = new ArrayList<>();
        StringBuilder out = new StringBuilder();
        Matcher matcher = MARKER.matcher(text);
        while (matcher.find()) {
            String token = normalizeKey(matcher.group(1));
            ScoredEvidence hit = byLabel.get(token);
            if (hit == null && !token.contains("|")) {
                // 模型省略 sourceId 只写事实 id / evt_id / chk_id 时兜底
                hit = byShort.get(token);
            }
            if (hit == null) {
                // 不认识的方括号原样保留（可能是资料里的普通文本）
                continue;
            }
            int index = indexOf(cited, hit);
            if (index < 0) {
                cited.add(hit);
                index = cited.size() - 1;
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement("[" + (index + 1) + "]"));
        }
        matcher.appendTail(out);
        if (cited.isEmpty()) {
            return new ResolvedAnswer("", List.of());
        }
        return new ResolvedAnswer(out.toString().strip(), List.copyOf(cited));
    }

    private static String normalizeKey(String key) {
        return key.strip().toUpperCase(Locale.ROOT).replace(" ", "");
    }

    private static int indexOf(List<ScoredEvidence> cited, ScoredEvidence target) {
        for (int i = 0; i < cited.size(); i++) {
            EvidenceItem a = cited.get(i).item();
            EvidenceItem b = target.item();
            if (a.type().equals(b.type()) && a.id().equals(b.id())) {
                return i;
            }
        }
        return -1;
    }
}
