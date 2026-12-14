"use client";

import { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import { createRun, executeRun, authorizeRun, revokeRun, getRunDetail, listRuns } from "@/services/agent";
import { listTasks } from "@/services/tasks";
import AuditTimeline from "@/components/agent/audit-timeline";
import { useIsLoggedIn } from "@/hooks/use-auth";
import { ErrorNotice, SkeletonRows } from "@/components/ui/states";
import { FACT_STATUS_MAP } from "@/lib/constants";
import { formatDateTime } from "@/lib/format-time";
import type { AgentActionLog, AgentRun, Fact, RunDetail } from "@/types";

/** Agent 中心面板（已切真实接口）：发起执行 → 编排 → L1 确认 / L2 授权。
 * 契约 8：authorize(approve=true) 后后端立即真实执行动作（create_task / update_fact），
 * 后端将 L1（执行前确认）与 L2（须授权）统一收敛到 authorize 入口，
 * 前端须为两者都渲染确认/授权按钮，否则动作会永远停在 pending。
 */

const RUN_STATUS_TEXT: Record<string, { label: string; className: string }> = {
  running: { label: "执行中", className: "bg-primary/15 text-primary" },
  succeeded: { label: "已完成", className: "bg-success/15 text-success" },
  failed: { label: "失败", className: "bg-danger/15 text-danger" },
  cancelled: { label: "已取消", className: "bg-secondary/15 text-muted" },
};

const LOG_RESULT_TEXT: Record<AgentActionLog["result"], string> = {
  pending: "待执行",
  executing: "执行中",
  success: "执行成功",
  failure: "执行失败",
  denied: "已拒绝",
  reverted: "已撤销",
};

function formatPayload(payload: string): string {
  try {
    return JSON.stringify(JSON.parse(payload), null, 2);
  } catch {
    return payload;
  }
}

function formatTime(value: string | null): string {
  return formatDateTime(value) || "-";
}

/** payload 中若携带新写入的事实数组则展示（create_task 场景为任务字段对象） */
function parsePayloadFacts(log: AgentActionLog): Fact[] {
  try {
    const parsed = JSON.parse(log.payload) as unknown;
    return Array.isArray(parsed) ? (parsed as Fact[]) : [];
  } catch {
    return [];
  }
}

export default function RunsPanel() {
  const authed = useIsLoggedIn();
  const [runs, setRuns] = useState<AgentRun[] | null>(null);
  const [detail, setDetail] = useState<RunDetail | null>(null);
  const [intent, setIntent] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  /** 确认/授权二次确认：处于确认态的日志 id（对齐答辩脚本的显式授权交互） */
  const [confirmingLogId, setConfirmingLogId] = useState<string | null>(null);
  /** 撤销二次确认：处于撤销确认态的日志 id（P1-2，任务/事实回退不可自动恢复，需显式确认） */
  const [revokingLogId, setRevokingLogId] = useState<string | null>(null);
  /** 审计时间线刷新版本号：授权/刷新执行详情后 +1，触发时间线重新拉取分页接口 */
  const [auditRefreshKey, setAuditRefreshKey] = useState(0);
  /** 执行记录失败重试版本号：+1 触发 effect 重拉（失败后不再停留在「正在加载…」） */
  const [runsRefreshKey, setRunsRefreshKey] = useState(0);

  /** 纯数据拉取（不含 setState），供事件处理器与 effect 复用 */
  const fetchRuns = useCallback(async (): Promise<AgentRun[]> => {
    const page = await listRuns({ page: 1, pageSize: 20 });
    return page.records;
  }, []);

  const fetchRunDetail = useCallback(async (runId: string): Promise<RunDetail> => {
    return getRunDetail(runId);
  }, []);

  const showError = useCallback((err: unknown, fallback: string) => {
    setError(err instanceof Error ? err.message : fallback);
  }, []);

  /** 初始加载：setState 位于异步回调（react-hooks/set-state-in-effect） */
  useEffect(() => {
    if (!authed) return;
    let cancelled = false;
    fetchRuns()
      .then((records) => {
        if (!cancelled) setRuns(records);
      })
      .catch((err: unknown) => {
        if (!cancelled) showError(err, "执行记录加载失败");
      });
    return () => {
      cancelled = true;
    };
  }, [authed, fetchRuns, showError, runsRefreshKey]);

  if (!authed) {
    return (
      <div className="space-y-3 text-center">
        <p className="text-sm text-warning">请先登录后使用 Agent 中心</p>
        <Link href="/login" className="inline-block text-sm text-primary hover:underline">
          前往登录 / 注册 →
        </Link>
      </div>
    );
  }

  const onCreateRun = async () => {
    const trimmed = intent.trim();
    if (!trimmed) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const run = await createRun({ intent: trimmed, triggerType: "manual" });
      setIntent("");
      const [records, nextDetail] = await Promise.all([fetchRuns(), fetchRunDetail(run.id)]);
      setRuns(records);
      setDetail(nextDetail);
      setNotice("编排已完成，请在下方对操作逐条「确认/授权」以真实执行");
    } catch (err) {
      showError(err, "创建执行记录失败");
    } finally {
      setBusy(false);
    }
  };

  const onExecute = async (runId: string) => {
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await executeRun(runId);
      setDetail(await fetchRunDetail(runId));
      setAuditRefreshKey((key) => key + 1);
      setNotice("编排已触发（异步执行），稍候刷新查看日志与待授权操作");
    } catch (err) {
      showError(err, "触发编排失败");
    } finally {
      setBusy(false);
    }
  };

  /** L1 确认 / L2 授权（契约 8）：approve=true 后后端立即真实执行，须刷新详情与任务列表 */
  const onAuthorize = async (runId: string, logIds: string[], approve: boolean) => {
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await authorizeRun(runId, { logIds, approve });
      const [nextDetail, tasks] = await Promise.all([fetchRunDetail(runId), listTasks({ page: 1, pageSize: 20 })]);
      setDetail(nextDetail);
      setAuditRefreshKey((key) => key + 1);
      setNotice(
        approve
          ? `授权成功，动作已真实执行；后端任务总数 ${tasks.total}，列表已同步`
          : "已拒绝该操作"
      );
    } catch (err) {
      showError(err, "授权操作失败");
    } finally {
      setBusy(false);
    }
  };

  /** 撤销已成功执行的动作（P1-2）：任务置 cancelled / 事实走 supersede 链回退，须刷新详情与任务列表 */
  const onRevoke = async (runId: string, logId: string) => {
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await revokeRun(runId, logId);
      const [nextDetail, tasks] = await Promise.all([fetchRunDetail(runId), listTasks({ page: 1, pageSize: 20 })]);
      setDetail(nextDetail);
      setAuditRefreshKey((key) => key + 1);
      setNotice(`撤销成功，动作已回退（后端任务总数 ${tasks.total}，列表已同步）`);
    } catch (err) {
      showError(err, "撤销操作失败");
    } finally {
      setBusy(false);
    }
  };

  /** 待确认/待授权动作：后端 L1（执行前确认）与 L2（须授权）统一走 authorize 入口执行，
   * 两者都需用户显式点击才会真实落库，故一并纳入待处理清单。 */
  const pendingActionLogs =
    detail?.logs.filter(
      (log) => (log.level === "L1" || log.level === "L2") && !log.authorized && log.result === "pending",
    ) ?? [];

  return (
    <div className="space-y-6">
      <section aria-label="发起执行" className="rounded-xl border border-secondary/10 bg-card p-4">
        <label htmlFor="intent" className="mb-2 block text-sm font-semibold text-content">
          发起 Agent 执行
        </label>
        <div className="flex flex-col gap-2 sm:flex-row">
          <input
            id="intent"
            value={intent}
            onChange={(e) => setIntent(e.target.value)}
            placeholder="例如：整理本月资产变动"
            className="min-w-0 flex-1 rounded-lg border border-secondary/20 bg-base px-3 py-2 text-sm text-content outline-none focus:border-primary"
          />
          <button
            type="button"
            onClick={() => void onCreateRun()}
            disabled={busy || !intent.trim()}
            className="shrink-0 rounded-lg bg-primary px-4 py-2 text-sm font-semibold text-primary-foreground disabled:opacity-60"
          >
            创建
          </button>
        </div>
      </section>

      {error &&
        (runs === null ? (
          <ErrorNotice
            message={error}
            onRetry={() => {
              setError(null);
              setRunsRefreshKey((key) => key + 1);
            }}
          />
        ) : (
          <p className="text-sm text-danger">{error}</p>
        ))}
      {notice && <p className="text-sm text-success">{notice}</p>}

      <section aria-label="执行记录列表" className="space-y-3">
        <h2 className="text-base font-semibold text-content">执行记录</h2>
        {runs === null && !error ? (
          <SkeletonRows rows={3} className="h-16 rounded-xl" />
        ) : runs === null ? null : runs.length === 0 ? (
          <p className="text-sm text-muted">暂无执行记录，先在上方发起一条</p>
        ) : (
          runs.map((run) => {
            // 后端返回枚举外状态时兜底展示，避免 undefined 取属性导致整页崩溃
            const status = RUN_STATUS_TEXT[run.status] ?? {
              label: run.status,
              className: "bg-secondary/15 text-muted",
            };
            const isActive = detail?.run.id === run.id;
            return (
              <div
                key={run.id}
                className={`flex flex-wrap items-center justify-between gap-3 rounded-xl border p-4 ${
                  isActive ? "border-primary/40 bg-card" : "border-secondary/10 bg-card"
                }`}
              >
                <button
                  type="button"
                  onClick={() => {
                    setError(null);
                    fetchRunDetail(run.id)
                      .then(setDetail)
                      .catch((err: unknown) => showError(err, "详情加载失败"));
                  }}
                  className="min-w-0 flex-1 text-left"
                >
                  <p className="truncate text-sm font-semibold text-content">{run.intent}</p>
                  <p className="mt-1 text-xs text-muted">
                    #{run.id} · {formatTime(run.startedAt)} 开始 · {status.label}
                  </p>
                </button>
                <div className="flex shrink-0 items-center gap-2">
                  <span className={`rounded-full px-2.5 py-0.5 text-xs ${status.className}`}>{status.label}</span>
                  {run.status === "running" && (
                    <button
                      type="button"
                      onClick={() => void onExecute(run.id)}
                      disabled={busy}
                      className="rounded-lg border border-primary/40 px-3 py-1.5 text-xs text-primary hover:bg-primary/10 disabled:opacity-60"
                    >
                      执行编排
                    </button>
                  )}
                </div>
              </div>
            );
          })
        )}
      </section>

      {detail && (
        <section aria-label="执行详情" className="space-y-3 rounded-xl border border-secondary/10 bg-card p-4">
          <div className="flex items-center justify-between gap-2">
            <h2 className="text-base font-semibold text-content">
              执行详情 #{detail.run.id}
              {pendingActionLogs.length > 0 && (
                <span className="ml-2 rounded-full bg-warning/15 px-2 py-0.5 text-xs text-warning">
                  {pendingActionLogs.length} 项待确认
                </span>
              )}
            </h2>
            <button
              type="button"
              onClick={() => {
                setError(null);
                setNotice(null);
                fetchRunDetail(detail.run.id)
                  .then((next) => {
                    setDetail(next);
                    setAuditRefreshKey((key) => key + 1);
                  })
                  .catch((err: unknown) => showError(err, "刷新失败"));
              }}
              disabled={busy}
              className="text-xs text-primary hover:underline disabled:opacity-60"
            >
              刷新
            </button>
          </div>
          {detail.run.summary && (
            <p className="rounded-lg bg-base p-3 text-sm leading-relaxed text-secondary">{detail.run.summary}</p>
          )}

          {detail.logs.length === 0 ? (
            <p className="text-sm text-muted">
              暂无操作日志：发起执行后，编排生成的操作将在此逐条展示并等待确认/授权
            </p>
          ) : (
            detail.logs.map((log) => {
              const isAuthTarget =
                (log.level === "L1" || log.level === "L2") && !log.authorized && log.result === "pending";
              const facts = parsePayloadFacts(log);
              return (
                <div key={log.id} className="rounded-lg border border-secondary/10 p-3">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <p className="text-sm font-semibold text-content">
                      <span className="mr-2 rounded-full bg-primary/10 px-2 py-0.5 text-xs text-primary">
                        {log.level}
                      </span>
                      {log.actionType}
                      {log.targetType && log.targetId ? ` → ${log.targetType} #${log.targetId}` : ""}
                    </p>
                    <span className="text-xs text-muted">{LOG_RESULT_TEXT[log.result]}</span>
                  </div>
                  <pre className="mt-2 overflow-x-auto rounded bg-base p-2 text-xs leading-relaxed text-secondary">
                    {formatPayload(log.payload)}
                  </pre>
                  {facts.length > 0 && (
                    <div className="mt-2 flex flex-wrap gap-2">
                      {facts.map((fact) => (
                        <span
                          key={fact.id}
                          className={`rounded-full px-2 py-0.5 text-xs ${
                            FACT_STATUS_MAP[fact.factStatus]?.bg ?? ""
                          } ${FACT_STATUS_MAP[fact.factStatus]?.text ?? "text-secondary"}`}
                        >
                          {fact.predicate}：{fact.objectValue}
                        </span>
                      ))}
                    </div>
                  )}
                  {isAuthTarget && (
                    <div className="mt-3 flex flex-wrap items-center gap-2">
                      {confirmingLogId === log.id ? (
                        <>
                          <span className="text-xs text-warning">
                            {log.level === "L1"
                              ? "确认执行？该操作将真实写入任务/事实"
                              : "确认授权？该操作将真实执行并写入任务/事实"}
                          </span>
                          <button
                            type="button"
                            onClick={() => {
                              setConfirmingLogId(null);
                              void onAuthorize(detail.run.id, [log.id], true);
                            }}
                            disabled={busy}
                            className="rounded-lg bg-warning px-3 py-1.5 text-xs font-bold text-black disabled:opacity-60"
                          >
                            确认授权
                          </button>
                          <button
                            type="button"
                            onClick={() => setConfirmingLogId(null)}
                            disabled={busy}
                            className="rounded-lg border border-secondary/40 px-3 py-1.5 text-xs text-secondary disabled:opacity-60"
                          >
                            取消
                          </button>
                        </>
                      ) : (
                        <>
                          <button
                            type="button"
                            onClick={() => setConfirmingLogId(log.id)}
                            disabled={busy}
                            className="rounded-lg bg-success px-3 py-1.5 text-xs font-semibold text-primary-foreground disabled:opacity-60"
                          >
                            {log.level === "L1" ? "确认执行（L1）" : "授权执行（L2）"}
                          </button>
                          <button
                            type="button"
                            onClick={() => void onAuthorize(detail.run.id, [log.id], false)}
                            disabled={busy}
                            className="rounded-lg border border-danger/40 px-3 py-1.5 text-xs text-danger disabled:opacity-60"
                          >
                            拒绝
                          </button>
                        </>
                      )}
                    </div>
                  )}
                  {log.result === "success" &&
                    (log.actionType === "create_task" || log.actionType === "update_fact") && (
                      <div className="mt-3 flex flex-wrap items-center gap-2">
                        {revokingLogId === log.id ? (
                          <>
                            <span className="text-xs text-warning">
                              {log.actionType === "create_task"
                                ? "确认撤销？对应任务将被取消"
                                : "确认撤销？事实将回退到变更前版本（历史保留）"}
                            </span>
                            <button
                              type="button"
                              onClick={() => {
                                setRevokingLogId(null);
                                void onRevoke(detail.run.id, log.id);
                              }}
                              disabled={busy}
                              className="rounded-lg bg-danger px-3 py-1.5 text-xs font-bold text-white disabled:opacity-60"
                            >
                              确认撤销
                            </button>
                            <button
                              type="button"
                              onClick={() => setRevokingLogId(null)}
                              disabled={busy}
                              className="rounded-lg border border-secondary/40 px-3 py-1.5 text-xs text-secondary disabled:opacity-60"
                            >
                              取消
                            </button>
                          </>
                        ) : (
                          <button
                            type="button"
                            onClick={() => setRevokingLogId(log.id)}
                            disabled={busy}
                            className="rounded-lg border border-accent/40 px-3 py-1.5 text-xs text-accent hover:bg-accent/10 disabled:opacity-60"
                          >
                            撤销此操作
                          </button>
                        )}
                      </div>
                    )}
                </div>
              );
            })
          )}

          {/* V3 跨界接线：审计时间线走第②线 GET /{id}/logs 分页接口（只读），
              与上方 run 详情内 logs 互补：此处展示授权人/时间/变更前后/执行摘要等审计字段 */}
          <div className="border-t border-secondary/10 pt-4">
            <h3 className="mb-3 text-sm font-semibold text-content">审计时间线</h3>
            <AuditTimeline runId={detail.run.id} refreshKey={auditRefreshKey} />
          </div>
        </section>
      )}
    </div>
  );
}