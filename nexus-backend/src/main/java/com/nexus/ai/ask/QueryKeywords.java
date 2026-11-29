package com.nexus.ai.ask;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 问句关键词抽取（最终版冲刺 A-4 / B-2 共用）。中文场景不依赖分词插件：
 * ① 领域同义词表把中文提问词映射为英文谓词片段（如「保修」→ warranty），直接用于 predicate 的 ILIKE 召回；
 * ② 中文串去掉停用字后按 2-4 字整段 + 滑窗 bigram/trigram 召回；
 * ③ 英文/数字串整体作为一个关键词（型号、年份）。纯函数，便于单测。
 */
public final class QueryKeywords {

    /** 单个关键词；predicateExpansion=true 表示来自谓词同义词表，命中谓词时权重更高 */
    public record Keyword(String term, double weight, boolean predicateExpansion) {
    }

    /**
     * @param keywords       去重后的关键词（按权重降序，最多 {@link #MAX_KEYWORDS} 个）
     * @param dateIntent     问题在问时间/日期（什么时候、截止、到期…）
     * @param amountIntent   问题在问金额（多少、价格、预算…）
     */
    public record Query(List<Keyword> keywords, boolean dateIntent, boolean amountIntent) {
        /** 高置信关键词（权重 ≥ minWeight）：用于事件/分片这类短文本召回，降低噪音 */
        public List<Keyword> strong(double minWeight) {
            return keywords.stream().filter(k -> k.weight() >= minWeight).toList();
        }
    }

    public static final int MAX_KEYWORDS = 16;
    public static final int MAX_PREDICATE_EXPANSIONS = 6;

    /** 主题词展开权重：问题点到的业务对象（保修、订阅、预算…）是最强信号 */
    static final double TOPIC_EXPANSION_WEIGHT = 1.8;
    /** 时间词展开权重：「到期/截止」只说明在问日期，不限定对象，权重低于主题词避免淹没主题 */
    static final double TIME_EXPANSION_WEIGHT = 0.8;

    /** 主题同义词：中文提问词 → 谓词片段（与 extraction-schema.md 5.2 受控谓词对齐；顺序即匹配优先级） */
    private static final Map<String, List<String>> TOPIC_SYNONYMS = new LinkedHashMap<>();

    static {
        TOPIC_SYNONYMS.put("自动续费", List.of("auto_renew"));
        TOPIC_SYNONYMS.put("订阅", List.of("subscription"));
        TOPIC_SYNONYMS.put("会员", List.of("subscription"));
        TOPIC_SYNONYMS.put("保修", List.of("warranty"));
        TOPIC_SYNONYMS.put("质保", List.of("warranty"));
        TOPIC_SYNONYMS.put("预算", List.of("budget"));
        TOPIC_SYNONYMS.put("多少钱", List.of("price", "budget"));
        TOPIC_SYNONYMS.put("价格", List.of("price"));
        TOPIC_SYNONYMS.put("费用", List.of("price", "budget"));
        TOPIC_SYNONYMS.put("证书", List.of("cert"));
        TOPIC_SYNONYMS.put("证件", List.of("cert"));
        TOPIC_SYNONYMS.put("执照", List.of("cert"));
        TOPIC_SYNONYMS.put("成绩单", List.of("cert"));
        TOPIC_SYNONYMS.put("任务", List.of("task"));
        TOPIC_SYNONYMS.put("待办", List.of("task"));
        TOPIC_SYNONYMS.put("课程", List.of("course"));
        TOPIC_SYNONYMS.put("上课", List.of("course"));
        TOPIC_SYNONYMS.put("排课", List.of("course"));
        TOPIC_SYNONYMS.put("目标", List.of("goal"));
        TOPIC_SYNONYMS.put("计划", List.of("goal"));
        TOPIC_SYNONYMS.put("项目", List.of("project"));
        TOPIC_SYNONYMS.put("品牌", List.of("brand"));
        TOPIC_SYNONYMS.put("型号", List.of("model"));
        TOPIC_SYNONYMS.put("序列号", List.of("serial"));
        TOPIC_SYNONYMS.put("订单", List.of("order"));
        TOPIC_SYNONYMS.put("购买", List.of("purchased"));
        TOPIC_SYNONYMS.put("买入", List.of("purchased"));
        TOPIC_SYNONYMS.put("地点", List.of("location"));
        TOPIC_SYNONYMS.put("位置", List.of("location"));
    }

    /** 时间同义词：说明问题在问日期/周期，映射到截止、到期、续费、排期类谓词片段 */
    private static final Map<String, List<String>> TIME_SYNONYMS = new LinkedHashMap<>();

    static {
        TIME_SYNONYMS.put("订阅周期", List.of("subscription_cycle"));
        TIME_SYNONYMS.put("续费", List.of("renewal", "renew"));
        TIME_SYNONYMS.put("截止", List.of("deadline", "until", "due"));
        TIME_SYNONYMS.put("期限", List.of("deadline", "until", "due"));
        TIME_SYNONYMS.put("到期日", List.of("until", "renewal", "_end"));
        TIME_SYNONYMS.put("到期", List.of("until", "renewal", "_end", "due"));
        TIME_SYNONYMS.put("过期", List.of("until", "expir", "_end"));
        TIME_SYNONYMS.put("周期", List.of("cycle"));
        TIME_SYNONYMS.put("每周", List.of("schedule", "cycle"));
        TIME_SYNONYMS.put("每月", List.of("cycle"));
        TIME_SYNONYMS.put("每年", List.of("cycle"));
    }

    private static final List<String> STOP_PHRASES = List.of(
            "什么时候", "什么时间", "哪一天", "几点", "多久", "时间", "日期", "日子",
            "有哪些", "有那些", "哪一些", "有没有", "哪几个", "是否", "是不是", "能不能", "可不可以",
            "怎么样", "怎么", "如何", "为什么", "多少", "几个", "一下", "请问", "帮我", "帮忙", "查一下", "看一下",
            "我的", "我有", "我要", "我想", "给我", "告诉我", "现在", "目前", "还有", "最近", "相关", "关于",
            "这个", "那个", "一个", "哪些", "什么", "可以", "需要", "应该", "知道", "记录", "资料", "信息", "情况");

    private static final Set<Character> STOP_CHARS = Set.of(
            '我', '你', '他', '她', '它', '的', '了', '是', '在', '有', '和', '与', '或', '吗', '呢', '啊', '吧',
            '把', '被', '给', '对', '从', '向', '也', '都', '还', '就', '又', '再', '很', '更', '最', '请', '帮',
            '个', '些', '哪', '几', '多', '少', '这', '那', '每', '某', '能', '可', '要', '想', '看', '找', '为',
            '之', '其', '并', '且', '等', '呀', '嘛', '哦', '哈', '啥', '里', '中', '上', '下');

    private static final Pattern ASCII_TOKEN = Pattern.compile("[a-z0-9][a-z0-9._-]+");
    private static final Pattern CJK_RUN = Pattern.compile("[\\u4e00-\\u9fff]+");
    private static final Pattern DATE_INTENT = Pattern.compile(
            "什么时候|何时|哪天|哪一天|几号|几点|多久|时间|日期|日子|到期|过期|截止|期限|周期|每周|每月|每年|deadline|when");
    private static final Pattern AMOUNT_INTENT = Pattern.compile(
            "多少|多少钱|价格|费用|金额|预算|花了|花掉|贵|便宜|元|块钱|cost|price|how much");

    private QueryKeywords() {
    }

    public static Query analyze(String rawQuestion) {
        String text = normalize(rawQuestion);
        boolean dateIntent = DATE_INTENT.matcher(text).find();
        boolean amountIntent = AMOUNT_INTENT.matcher(text).find();

        Map<String, Keyword> keywords = new LinkedHashMap<>();
        // ① 同义词展开（主题词优先于时间词）；已命中的中文词从后续切分文本中移除，避免产生「保」「修」类碎片
        String remaining = expand(text, TOPIC_SYNONYMS, TOPIC_EXPANSION_WEIGHT, true, keywords);
        remaining = expand(remaining, TIME_SYNONYMS, TIME_EXPANSION_WEIGHT, false, keywords);

        // ② 英文/数字串整体保留（型号、年份）
        Matcher ascii = ASCII_TOKEN.matcher(remaining);
        while (ascii.find()) {
            put(keywords, new Keyword(ascii.group(), 1.2, false));
        }

        // ③ 中文串：去停用短语/停用字 → 2-4 字整段 + 长串滑窗
        Matcher cjk = CJK_RUN.matcher(remaining);
        while (cjk.find()) {
            for (String segment : splitByStop(cjk.group())) {
                int len = segment.length();
                if (len < 2) {
                    continue;
                }
                put(keywords, new Keyword(segment, len <= 4 ? 1.2 : 1.0, false));
                if (len > 4) {
                    // 滑窗 4/3/2 字：4 字窗对准「毕业设计」这类实体名，3/2 字窗兜底修饰词
                    for (int n = Math.min(4, len - 1); n >= 2; n--) {
                        for (int i = 0; i + n <= len; i++) {
                            double weight = switch (n) {
                                case 4 -> 0.8;
                                case 3 -> 0.7;
                                default -> 0.5;
                            };
                            put(keywords, new Keyword(segment.substring(i, i + n), weight, false));
                        }
                    }
                }
            }
        }

        List<Keyword> ordered = keywords.values().stream()
                .sorted((a, b) -> {
                    int byWeight = Double.compare(b.weight(), a.weight());
                    return byWeight != 0 ? byWeight : Integer.compare(b.term().length(), a.term().length());
                })
                .limit(MAX_KEYWORDS)
                .toList();
        return new Query(ordered, dateIntent, amountIntent);
    }

    /** 全角转半角 + 小写 + 去标点（保留中英文、数字、空白与型号常见符号） */
    public static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String text = Normalizer.normalize(raw, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return text.replaceAll("[^\\u4e00-\\u9fff\\sa-z0-9._+/-]", " ").replaceAll("\\s+", " ").strip();
    }

    /**
     * 同义词展开。主题词命中后自身也保留为普通关键词（用于原文/证据 ILIKE）；
     * 时间词（到期、截止…）太泛，只展开为谓词片段、不作为关键词，避免证据里凡带「到期」二字都被召回。
     * 展开总数封顶，命中词从文本中移除后返回剩余文本。
     */
    private static String expand(String text, Map<String, List<String>> synonyms, double expansionWeight,
                                 boolean keepPhrase, Map<String, Keyword> keywords) {
        String remaining = text;
        int expansions = 0;
        for (Map.Entry<String, List<String>> entry : synonyms.entrySet()) {
            String phrase = entry.getKey();
            if (!remaining.contains(phrase)) {
                continue;
            }
            if (keepPhrase) {
                put(keywords, new Keyword(phrase, 1.2, false));
            }
            for (String predicate : entry.getValue()) {
                if (expansions < MAX_PREDICATE_EXPANSIONS) {
                    put(keywords, new Keyword(predicate, expansionWeight, true));
                    expansions++;
                }
            }
            remaining = remaining.replace(phrase, " ");
        }
        return remaining;
    }

    private static List<String> splitByStop(String run) {
        String current = run;
        for (String phrase : STOP_PHRASES) {
            current = current.replace(phrase, " ");
        }
        StringBuilder segment = new StringBuilder();
        List<String> segments = new ArrayList<>();
        for (char c : current.toCharArray()) {
            if (c == ' ' || STOP_CHARS.contains(c)) {
                if (segment.length() > 0) {
                    segments.add(segment.toString());
                    segment.setLength(0);
                }
            } else {
                segment.append(c);
            }
        }
        if (segment.length() > 0) {
            segments.add(segment.toString());
        }
        return segments;
    }

    /** 先到先得（同义词展开先于滑窗碎片），保持插入顺序 */
    private static void put(Map<String, Keyword> keywords, Keyword keyword) {
        keywords.putIfAbsent(keyword.term(), keyword);
    }

    /** 去重后的关键词列表（仅用于测试与日志） */
    static Set<String> terms(List<Keyword> keywords) {
        Set<String> terms = new LinkedHashSet<>();
        keywords.forEach(k -> terms.add(k.term()));
        return terms;
    }
}
