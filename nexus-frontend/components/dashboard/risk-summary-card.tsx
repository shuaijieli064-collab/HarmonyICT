"use client";

import { createElement, useState, type KeyboardEvent } from "react";
import Link from "next/link";
import { ChevronDown, LoaderCircle } from "lucide-react";
import { RISK_LEVEL_MAP } from "@/lib/constants";
import { riskLevelIconOf } from "@/lib/icons";
import { formatDateTime } from "@/lib/format-time";
import { getRiskDetail } from "@/services/risks";
import type { Fact, RiskItem, RiskHandleStatus } from "@/types";

/** 风险处理状态 → 展示文案与配色（契约 6：open/acknowledged/resolved） */
const RISK_STATUS_MAP: Record<RiskHandleStatus, { label: string; cls: string }> = {
  open: { label: "待处理", cls: "bg-warning/15 text-warning" },
  acknowledged: { label: "已确认", cls: "bg-primary/15 text-primary" },
  resolved: { label: "已解决", cls: "bg-success/15 text-success" },
};

/** 风险摘要卡：L2 语义卡——左侧 3px 等级色条 + 等级徽章 + 触发规则 + 原因 + 关联事实数
 * flat 面（无 blur）：风险列表可能同屏 N 张，玻璃 blur 会突破性能红线。
 * expandable（驾驶舱用）：点击整卡内联展开风险依据（relatedFacts 懒加载，与情报中心风险列表同源接口）。
 */
export default function RiskSummaryCard({ risk, expandable = false }: { risk: RiskItem; expandable?: boolean }) {
  const level = RISK_LEVEL_MAP[risk.level];
  // createElement 内联：iconOf 返回静态 lucide 组件引用；避免把动态组件赋给局部大写变量
  // 触发 react-hooks/static-components（该规则要求组件声明在渲染函数之外）。
  const levelIcon = createElement(riskLevelIconOf(risk.level), {
    size: 15,
    strokeWidth: 2,
    className: `shrink-0 ${level.text}`,
    "aria-hidden": true,
  } as const);
  const stripColor =
    risk.level === "high" ? "border-l-danger" : risk.level === "medium" ? "border-l-warning" : "border-l-success";

  const [expanded, setExpanded] = useState(false);
  const [facts, setFacts] = useState<Fact[] | null>(null);
  const [meta, setMeta] = useState<{ status: RiskHandleStatus; updatedAt: string } | null>(null);
  const [loadFailed, setLoadFailed] = useState(false);

  const toggleExpand = () => {
    const next = !expanded;
    setExpanded(next);
    if (next && facts === null && !loadFailed) {
      getRiskDetail(risk.id)
        .then((detail) => {
          setFacts(detail.relatedFacts);
          setMeta({ status: detail.risk.status, updatedAt: detail.risk.updatedAt });
        })
        .catch(() => {
          setLoadFailed(true);
        });
    }
  };

  const interactive = expandable ? "cursor-pointer select-none" : "";

  return (
    <div
      className={`card-flat shimmer rounded-xl border-l-[3px] p-4 ${stripColor} ${
        risk.level === "high" ? "glow-danger" : ""
      } ${interactive}`}
      {...(expandable
        ? {
            role: "button",
            tabIndex: 0,
            "aria-expanded": expanded,
            "aria-label": `${risk.title}，点击${expanded ? "收起" : "查看"}风险依据`,
            onClick: toggleExpand,
            onKeyDown: (e: KeyboardEvent<HTMLDivElement>) => {
              if (e.key === "Enter" || e.key === " ") {
                e.preventDefault();
                toggleExpand();
              }
            },
          }
        : {})}
    >
      <div className="flex items-center justify-between gap-2">
        <p className="flex min-w-0 items-center gap-2 text-sm font-semibold text-content">
          {levelIcon}
          <span className="truncate">{risk.title}</span>
        </p>
        <span className={`flex shrink-0 items-center gap-1 rounded-full px-2.5 py-0.5 text-xs ${level.bg} ${level.text}`}>
          {level.label}
        </span>
      </div>
      {risk.ruleCode && (
        <span className="mt-2 inline-block rounded-full bg-accent/10 px-2.5 py-0.5 font-mono text-xs text-primary">
          规则 {risk.ruleCode}
        </span>
      )}
      <p className="mt-2 text-xs leading-relaxed text-secondary">{risk.reason}</p>
      {risk.relatedFactCount !== null && (
        <p className="mt-2 text-xs text-muted">关联事实 {risk.relatedFactCount} 条</p>
      )}
      {expandable && (
        <p className="mt-2 flex items-center gap-1 text-xs text-primary">
          {expanded ? "收起风险依据" : "展开风险依据"}
          <ChevronDown
            size={13}
            strokeWidth={2}
            aria-hidden="true"
            className={`transition-transform duration-200 ${expanded ? "rotate-180" : ""}`}
          />
        </p>
      )}
      {expandable && expanded && (
        <div className="mt-3 rounded-lg border border-secondary/10 bg-card p-3">
          {meta && (
            <p className="mb-2 text-xs text-muted">
              状态：
              <span className={`ml-1 rounded-full px-2 py-0.5 ${RISK_STATUS_MAP[meta.status].cls}`}>
                {RISK_STATUS_MAP[meta.status].label}
              </span>
              <span className="ml-2">更新于 {formatDateTime(meta.updatedAt)}</span>
            </p>
          )}
          {loadFailed ? (
            <p className="text-xs text-danger">风险依据加载失败，请稍后重试</p>
          ) : facts === null ? (
            <p className="flex items-center gap-1.5 text-xs text-muted">
              <LoaderCircle size={12} strokeWidth={2} className="animate-spin" aria-hidden="true" />
              正在加载事实快照…
            </p>
          ) : facts.length === 0 ? (
            <p className="text-xs text-muted">无关联事实</p>
          ) : (
            <ul className="space-y-1.5">
              {facts.map((fact) => (
                <li key={fact.id} className="text-xs leading-relaxed text-secondary">
                  <Link
                    href={`/world-model?factId=${fact.id}`}
                    className="text-primary hover:underline"
                    title="在世界模型中查看该事实"
                  >
                    {fact.predicate}
                  </Link>
                  ：{fact.objectValue}
                  {fact.unit ? ` ${fact.unit}` : ""} · 置信度 {fact.confidence}
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
    </div>
  );
}
