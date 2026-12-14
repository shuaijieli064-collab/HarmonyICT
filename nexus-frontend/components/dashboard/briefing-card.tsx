"use client";

import Link from "next/link";
import { Sparkles } from "lucide-react";
import { formatDateTime } from "@/lib/format-time";
import type { BriefingHighlight, BriefingResponse } from "@/services/briefing";

/** 简报高亮等级 → 徽标配色（与 RISK_LEVEL_MAP 口径一致） */
const LEVEL_STYLES: Record<string, string> = {
  high: "bg-danger/15 text-danger",
  medium: "bg-warning/15 text-warning",
  low: "bg-success/15 text-success",
};

const LEVEL_LABEL: Record<string, string> = {
  high: "高",
  medium: "中",
  low: "低",
};

/** 单条高亮：ruleCode 徽标可回指规则，evidence 可跳事实详情（世界模型）。 */
function HighlightRow({ highlight }: { highlight: BriefingHighlight }) {
  return (
    <li className="rounded-lg border border-secondary/10 bg-card p-3">
      <div className="flex flex-wrap items-center gap-2">
        <span
          className={`rounded-full px-2.5 py-0.5 text-xs font-medium ${
            LEVEL_STYLES[highlight.level] ?? "bg-secondary/15 text-muted"
          }`}
        >
          {LEVEL_LABEL[highlight.level] ?? highlight.level}
        </span>
        <span className="rounded-md bg-secondary/10 px-2 py-0.5 font-mono text-xs text-muted">
          {highlight.ruleCode}
        </span>
        <p className="min-w-0 flex-1 text-sm text-content">{highlight.title}</p>
      </div>
      {highlight.advice && (
        <p className="mt-1.5 pl-1 text-xs leading-relaxed text-muted">{highlight.advice}</p>
      )}
      {highlight.evidence.length > 0 && (
        <div className="mt-1.5 flex flex-wrap gap-1.5">
          {highlight.evidence.map((evidence) => (
            <Link
              key={evidence.factId}
              href={`/world-model?factId=${evidence.factId}`}
              className="rounded-md bg-secondary/10 px-2 py-0.5 font-mono text-xs text-primary hover:underline"
              title={evidence.snippet}
            >
              证据 · {evidence.snippet.length > 24 ? `${evidence.snippet.slice(0, 24)}…` : evidence.snippet}
            </Link>
          ))}
        </div>
      )}
    </li>
  );
}

/** 今日简报卡片（P1-1）：驾驶舱顶部，聚合规则命中 + 任务截止 + 即将到期事实。 */
export default function BriefingCard({ briefing }: { briefing: BriefingResponse }) {
  return (
    <section aria-label="今日简报" className="rounded-xl border border-secondary/10 bg-card p-4">
      <div className="mb-3 flex items-center justify-between gap-2">
        <h2 className="flex items-center gap-2 text-base font-semibold text-content">
          <Sparkles className="h-4 w-4 text-primary" aria-hidden />
          {briefing.type === "weekly" ? "本周简报" : "今日简报"}
        </h2>
        <span className="text-xs text-muted">
          {formatDateTime(briefing.generatedAt)} 生成
        </span>
      </div>
      <p className="mb-3 text-sm leading-relaxed text-content">{briefing.summary}</p>
      {briefing.highlights.length > 0 ? (
        <ul className="space-y-2">
          {briefing.highlights.map((highlight, index) => (
            // 同规则命中多条同名风险时 ruleCode-title 组合会重复，追加序号保证 key 唯一
            <HighlightRow key={`${highlight.ruleCode}-${highlight.title}-${index}`} highlight={highlight} />
          ))}
        </ul>
      ) : (
        <p className="rounded-xl border border-secondary/10 bg-card p-4 text-sm text-muted">
          今日无高亮：规则未命中且无任务截止与即将到期事实，继续保持
        </p>
      )}
    </section>
  );
}