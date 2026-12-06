"use client";

import { useEffect, useState } from "react";
import Link from "next/link";
import StatusCard from "@/components/dashboard/status-card";
import EventTimeline from "@/components/dashboard/event-timeline";
import RiskSummaryCard from "@/components/dashboard/risk-summary-card";
import AgentTaskCard from "@/components/dashboard/agent-task-card";
import GoalProgressCard from "@/components/dashboard/goal-progress";
import TodayActions from "@/components/dashboard/today-actions";
import BriefingCard from "@/components/dashboard/briefing-card";
import WelcomeHero from "@/components/dashboard/welcome-hero";
import { listEvents } from "@/services/world";
import { listRisks } from "@/services/risks";
import { listRuns } from "@/services/agent";
import { getDashboardSummary, getHealthScore } from "@/services/dashboard";
import { getBriefing } from "@/services/briefing";
import { isLoggedIn } from "@/services/auth";
import { AuthExpiredError } from "@/lib/http";
import { USE_MOCK_FALLBACK } from "@/lib/constants";
import { MOCK_ACTIONS, MOCK_GOALS } from "@/mock/dashboard";
import HealthGauge from "@/components/dashboard/health-gauge";
import type {
  AgentRun,
  AgentTask,
  EventItem,
  HealthScore,
  Risk,
  RiskItem,
  StatusMetric,
  WorldEvent,
} from "@/types";
import type { BriefingResponse } from "@/services/briefing";

/** 驾驶舱数据区（已切真实接口）：状态指标、近期事件、风险摘要、Agent 任务。
 * 目标进度与今日行动契约暂无对应接口，沿用 Mock（mock/dashboard.ts 已标注）。
 */

function toStatusMetric(metrics: {
  factTotal: number;
  entityTotal: number;
  openRiskTotal: number;
  taskTotal: number;
}): StatusMetric[] {
  return [
    { id: "facts", label: "已沉淀事实", value: String(metrics.factTotal), hint: "AI 抽取入库" },
    { id: "entities", label: "世界实体", value: String(metrics.entityTotal), hint: "人 / 资产 / 事件等" },
    { id: "risks", label: "待处理风险", value: String(metrics.openRiskTotal), hint: "状态 open" },
    { id: "tasks", label: "任务总数", value: String(metrics.taskTotal), hint: "手动 / 风险 / Agent" },
  ];
}

/** 事件条目 → 时间线展示（世界模型事件统一按 fact 类别着色） */
function toTimelineEvent(event: EventItem): WorldEvent {
  return {
    id: event.id,
    title: event.title,
    description: event.description || event.eventType,
    occurredAt: event.occurredAt.replace("T", " ").slice(0, 16),
    kind: "fact",
  };
}

/** 风险条目 → 摘要卡（关联事实数需详情接口，摘要层置 null 隐藏） */
function toRiskItem(risk: Risk): RiskItem {
  return {
    id: risk.id,
    level: risk.level,
    title: risk.title,
    reason: risk.description || (risk.ruleCode ? `触发规则 ${risk.ruleCode}` : risk.riskType),
    ruleCode: risk.ruleCode,
    relatedFactCount: null,
  };
}

/** run 状态 → Agent 任务卡状态（契约 8 后端枚举 running/succeeded/failed/cancelled） */
function toAgentTask(run: AgentRun): AgentTask {
  const status: AgentTask["status"] =
    run.status === "running"
      ? "running"
      : run.status === "succeeded"
        ? "done"
        : run.status === "cancelled"
          ? "cancelled"
          : "failed";
  return {
    id: run.id,
    title: run.intent,
    status,
    updatedAt: (run.finishedAt ?? run.startedAt ?? "").replace("T", " ").slice(0, 16),
  };
}

type LoadState =
  | { phase: "loading" }
  | { phase: "error"; message: string; needLogin: boolean }
  | {
      phase: "ready";
      metrics: StatusMetric[];
      events: WorldEvent[];
      risks: RiskItem[];
      runs: AgentTask[];
      health: HealthScore | null;
      briefing: BriefingResponse | null;
      /** 简报/健康度独立接口失败时降级提示（不静默隐藏，让用户知道「挂了」而不是「没数据」） */
      briefingFailed: boolean;
      healthFailed: boolean;
    };

export default function DashboardData() {
  const [state, setState] = useState<LoadState>({ phase: "loading" });
  /** 失败重试版本号：+1 触发 effect 重拉 */
  const [refreshKey, setRefreshKey] = useState(0);

  /** 数据加载：setState 全部位于异步回调（react-hooks/set-state-in-effect） */
  useEffect(() => {
    let cancelled = false;
    const load = (async (): Promise<LoadState> => {
      if (!isLoggedIn()) {
        return { phase: "error", message: "请先登录后再查看驾驶舱数据", needLogin: true };
      }
      try {
        // 概览指标走聚合接口（一次返回计数与风险分布），事件/风险/Agent 列表仍取各自契约接口；
        // 健康度/今日简报独立接口失败不阻塞驾驶舱（降级为 null 隐藏对应卡片，但保留失败标记做轻提示）
        const [summary, risks, events, runs, healthResult, briefingResult] = await Promise.allSettled([
          getDashboardSummary(),
          listRisks({ status: "open", page: 1, pageSize: 5 }),
          listEvents({ page: 1, pageSize: 5 }),
          listRuns({ page: 1, pageSize: 3 }),
          getHealthScore(),
          getBriefing("daily"),
        ]);
        if (summary.status !== "fulfilled") throw summary.reason;
        const health = healthResult.status === "fulfilled" ? healthResult.value : null;
        const briefing = briefingResult.status === "fulfilled" ? briefingResult.value : null;
        return {
          phase: "ready",
          metrics: toStatusMetric({
            factTotal: summary.value.factTotal,
            entityTotal: summary.value.entityTotal,
            openRiskTotal: summary.value.openRiskTotal,
            taskTotal: summary.value.taskTotal,
          }),
          events: events.status === "fulfilled" ? events.value.records.map(toTimelineEvent) : [],
          risks: risks.status === "fulfilled" ? risks.value.records.map(toRiskItem) : [],
          runs: runs.status === "fulfilled" ? runs.value.records.map(toAgentTask) : [],
          health,
          briefing,
          briefingFailed: briefingResult.status === "rejected",
          healthFailed: healthResult.status === "rejected",
        };
      } catch (err) {
        if (err instanceof AuthExpiredError) {
          return { phase: "error", message: "登录已失效，请重新登录后再查看驾驶舱数据", needLogin: true };
        }
        return {
          phase: "error",
          message: err instanceof Error ? err.message : "数据加载失败，请确认后端 8080 已启动",
          needLogin: false,
        };
      }
    })();
    load
      .then((next) => {
        if (!cancelled) setState(next);
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          setState({
            phase: "error",
            message: err instanceof Error ? err.message : "数据加载失败，请确认后端 8080 已启动",
            needLogin: false,
          });
        }
      });
    return () => {
      cancelled = true;
    };
  }, [refreshKey]);

  if (state.phase !== "ready") {
    if (state.phase === "loading") {
      // 骨架屏：形状匹配布局（指标卡 + 双面板），替代文字加载
      return (
        <section aria-label="驾驶舱加载中" className="space-y-6">
          <div className="grid grid-cols-2 gap-4 lg:grid-cols-4">
            {Array.from({ length: 4 }).map((_, index) => (
              <div key={index} className="skeleton h-24 rounded-xl" />
            ))}
          </div>
          <div className="grid gap-6 lg:grid-cols-2">
            <div className="skeleton h-56 rounded-xl" />
            <div className="skeleton h-56 rounded-xl" />
          </div>
        </section>
      );
    }
    // 未登录：渲染产品欢迎区（能力速览 + 登录 CTA），登录后该区块被真实数据面板替换
    if (state.phase === "error" && state.needLogin) {
      return <WelcomeHero />;
    }
    return (
      <section
        aria-label="驾驶舱数据"
        className="flex min-h-40 items-center justify-center rounded-xl border border-secondary/10 bg-card"
      >
        <div className="space-y-3 text-center">
          <p className="text-sm text-warning">{state.message}</p>
          {state.needLogin ? (
            <Link href="/login" className="inline-block text-sm text-primary hover:underline">
              前往登录 / 注册 →
            </Link>
          ) : (
            <button
              type="button"
              onClick={() => {
                setState({ phase: "loading" });
                setRefreshKey((key) => key + 1);
              }}
              className="inline-block rounded-lg bg-primary/15 px-3 py-1.5 text-sm font-semibold text-primary transition-colors hover:bg-primary/25"
            >
              重试
            </button>
          )}
        </div>
      </section>
    );
  }

  return (
    <>
      {state.briefing ? (
        <section aria-label="今日简报">
          <BriefingCard briefing={state.briefing} />
        </section>
      ) : (
        state.briefingFailed && (
          <p
            role="status"
            className="rounded-xl border border-warning/30 bg-warning/10 px-4 py-2 text-xs text-warning"
          >
            今日简报暂时不可用（简报服务异常），其余数据不受影响，可稍后刷新重试。
          </p>
        )
      )}
      {state.health ? (
        <section aria-label="世界模型健康度">
          <HealthGauge health={state.health} />
        </section>
      ) : (
        state.healthFailed && (
          <p
            role="status"
            className="rounded-xl border border-warning/30 bg-warning/10 px-4 py-2 text-xs text-warning"
          >
            健康度暂时不可用（评分服务异常），其余数据不受影响。
          </p>
        )
      )}
      <section aria-label="当前状态">
        <div className="grid grid-cols-2 gap-4 lg:grid-cols-4">
          {state.metrics.map((metric) => (
            <StatusCard key={metric.id} metric={metric} />
          ))}
        </div>
      </section>

      <div className="grid gap-6 lg:grid-cols-2">
        <section aria-label="近期事件">
          <h2 className="mb-3 text-base font-semibold text-content">近期事件</h2>
          {state.events.length === 0 ? (
            <p className="rounded-xl border border-secondary/10 bg-card p-4 text-sm text-muted">
              暂无事件：上传资料并完成抽取后，这里会展示世界模型的最新动态
            </p>
          ) : (
            <EventTimeline events={state.events} />
          )}
        </section>

        <div className="space-y-6">
          <section aria-label="风险摘要">
            <h2 className="mb-3 text-base font-semibold text-content">风险摘要</h2>
            {state.risks.length === 0 ? (
              <p className="rounded-xl border border-secondary/10 bg-card p-4 text-sm text-muted">
                暂无待处理风险
              </p>
            ) : (
              <div className="space-y-3">
                {state.risks.map((risk) => (
                  <RiskSummaryCard key={risk.id} risk={risk} />
                ))}
              </div>
            )}
          </section>

          <section aria-label="Agent 任务">
            <h2 className="mb-3 text-base font-semibold text-content">Agent 任务</h2>
            {state.runs.length === 0 ? (
              <p className="rounded-xl border border-secondary/10 bg-card p-4 text-sm text-muted">
                暂无执行记录，可在 Agent 中心发起
              </p>
            ) : (
              <div className="space-y-3">
                {state.runs.map((run) => (
                  <AgentTaskCard key={run.id} task={run} />
                ))}
              </div>
            )}
          </section>
        </div>
      </div>

      <section aria-label="目标进度">
        <h2 className="mb-3 text-base font-semibold text-content">目标进度</h2>
        {USE_MOCK_FALLBACK ? (
          <div className="grid gap-4 md:grid-cols-2 lg:grid-cols-3">
            {MOCK_GOALS.map((goal) => (
              <GoalProgressCard key={goal.id} goal={goal} />
            ))}
          </div>
        ) : (
          <p className="rounded-xl border border-secondary/10 bg-card p-4 text-sm text-muted">
            目标进度为演示数据（契约暂无对应接口），设 NEXT_PUBLIC_USE_MOCK_DATA=true 开启
          </p>
        )}
      </section>

      <section aria-label="今日行动">
        <h2 className="mb-3 text-base font-semibold text-content">今日行动</h2>
        {USE_MOCK_FALLBACK ? (
          <TodayActions actions={MOCK_ACTIONS} />
        ) : (
          <p className="rounded-xl border border-secondary/10 bg-card p-4 text-sm text-muted">
            今日行动为演示数据（契约暂无对应接口），设 NEXT_PUBLIC_USE_MOCK_DATA=true 开启
          </p>
        )}
      </section>
    </>
  );
}