"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import Link from "next/link";
import { History } from "lucide-react";
import { createEntity, deleteEvent, getFactHistory, listEntities, listEvents, listFacts, parseEntityAttributes, updateEvent } from "@/services/world";
import { ApiError } from "@/lib/http";
import { useIsLoggedIn } from "@/hooks/use-auth";
import { ENTITY_TYPE_MAP, FACT_LIFECYCLE_LABEL, FACT_STATUS_MAP } from "@/lib/constants";
import { formatDateTime } from "@/lib/format-time";
import { SkeletonRows } from "@/components/ui/states";
import type { Entity, EntityType, EventItem, Fact } from "@/types";

/** 世界模型面板（真实接口）：实体列表 + 创建表单 + 事件管理（编辑/删除）+ 事实列表。
 * 创建实体重名返回契约 20104，界面区分提示「已存在同名实体」；
 * 事实列表用于联调时核对抽取轮询的落库结果（confidence/factStatus）。
 * 事件编辑/删除为 12-14 增补契约 6.2（md 导入链路审查问题 #2）。
 * highlightFactId：简报证据跳转携带，事实列表命中则滚动定位 + 高亮。
 * 列表分页：初始各拉一页（实体 20 / 事件 10 / 事实 10），底部「加载更多」按 total 增量追加。
 */

const ENTITY_TYPE_OPTIONS: EntityType[] = ["person", "asset", "event", "document", "org"];
const EVENT_TYPE_OPTIONS: Array<{ value: string; label: string }> = [
  { value: "asset", label: "资产" },
  { value: "education", label: "教育" },
  { value: "career", label: "职业" },
  { value: "health", label: "健康" },
  { value: "contract", label: "合同" },
  { value: "other", label: "其他" },
];
const ENTITY_PAGE_SIZE = 20;
const EVENT_PAGE_SIZE = 10;
const FACT_PAGE_SIZE = 10;

function eventTypeLabel(value: string): string {
  return EVENT_TYPE_OPTIONS.find((option) => option.value === value)?.label ?? value;
}

/** ISO → datetime-local 输入值（本地时区，分钟精度） */
function toDatetimeLocal(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return "";
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

function formatAttributes(entity: Entity): string {
  const attributes = parseEntityAttributes(entity.attributes);
  const entries = Object.entries(attributes);
  if (entries.length === 0) return "-";
  return entries.map(([key, value]) => `${key}: ${String(value)}`).join(" · ");
}

/** 事实历史版本块：undefined=加载中 / "failed"=加载失败 / []=暂无历史 / 列表=版本链 */
function FactHistoryBlock({ history }: { history: Fact[] | "failed" | undefined }) {
  if (history === undefined) {
    return <p className="text-xs text-muted">正在加载历史版本…</p>;
  }
  if (history === "failed") {
    return <p className="text-xs text-danger">历史版本加载失败，请收起后重试</p>;
  }
  if (history.length === 0) {
    return <p className="text-xs text-muted">该事实暂无历史版本（当前为唯一版本）</p>;
  }
  return (
    <ol className="space-y-1.5">
      {history.map((version, index) => (
        <li key={version.id} className="flex items-center gap-2 text-xs">
          <span className="font-mono text-muted">v{history.length - index}</span>
          <span className="text-content">{version.objectValue}</span>
          <span className="text-secondary">
            {FACT_LIFECYCLE_LABEL[version.status] ?? version.status}
          </span>
          <span className="ml-auto font-mono text-muted">
            {formatDateTime(version.createdAt)}
          </span>
        </li>
      ))}
    </ol>
  );
}

export default function WorldPanel({ highlightFactId = null }: { highlightFactId?: string | null }) {
  const authed = useIsLoggedIn();
  const [entities, setEntities] = useState<Entity[] | null>(null);
  const [entityTotal, setEntityTotal] = useState(0);
  const [events, setEvents] = useState<EventItem[] | null>(null);
  const [eventTotal, setEventTotal] = useState(0);
  const [facts, setFacts] = useState<Fact[] | null>(null);
  const [factTotal, setFactTotal] = useState(0);
  const [loadingMore, setLoadingMore] = useState<"entities" | "events" | "facts" | null>(null);
  /** 事件编辑状态：null=无编辑；否则为正在编辑的事件 ID 与表单值 */
  const [editingEvent, setEditingEvent] = useState<{
    id: string;
    title: string;
    description: string;
    eventType: string;
    occurredAtLocal: string;
  } | null>(null);
  const [eventBusy, setEventBusy] = useState(false);
  const [historyId, setHistoryId] = useState<string | null>(null);
  /** factId → 历史版本列表；"failed" 哨兵区分加载失败与「正在加载」（失败不伪装成空数据） */
  const [historyById, setHistoryById] = useState<Record<string, Fact[] | "failed">>({});
  const highlightRef = useRef<HTMLLIElement | null>(null);

  /** 展开/收起事实历史版本（扩展 B 组：链式失效保留的 superseded 行按时间倒序）。
   * 请求在 updater 外发起（updater 必须为纯函数，StrictMode 下会被重复调用）；失败写 "failed" 哨兵（不重发）。
   */
  const toggleHistory = useCallback(
    async (factId: string) => {
      setHistoryId((prev) => (prev === factId ? null : factId));
      if (historyById[factId]) return;
      try {
        const versions = await getFactHistory(factId);
        setHistoryById((prev) => ({ ...prev, [factId]: versions }));
      } catch {
        setHistoryById((prev) => ({ ...prev, [factId]: "failed" }));
      }
    },
    [historyById]
  );
  const [formOpen, setFormOpen] = useState(false);
  const [entityType, setEntityType] = useState<EntityType>("asset");
  const [name, setName] = useState("");
  const [attributesText, setAttributesText] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const fetchEntities = useCallback(
    async (page: number): Promise<{ records: Entity[]; total: number }> => {
      const result = await listEntities({ page, pageSize: ENTITY_PAGE_SIZE });
      return { records: result.records, total: result.total };
    },
    []
  );

  const fetchFacts = useCallback(
    async (page: number): Promise<{ records: Fact[]; total: number }> => {
      const result = await listFacts({ page, pageSize: FACT_PAGE_SIZE });
      return { records: result.records, total: result.total };
    },
    []
  );

  const fetchEvents = useCallback(
    async (page: number): Promise<{ records: EventItem[]; total: number }> => {
      const result = await listEvents({ page, pageSize: EVENT_PAGE_SIZE });
      return { records: result.records, total: result.total };
    },
    []
  );

  useEffect(() => {
    if (!authed) return;
    let cancelled = false;
    Promise.all([fetchEntities(1), fetchEvents(1), fetchFacts(1)])
      .then(([entityPage, eventPage, factPage]) => {
        if (!cancelled) {
          setEntities(entityPage.records);
          setEntityTotal(entityPage.total);
          setEvents(eventPage.records);
          setEventTotal(eventPage.total);
          setFacts(factPage.records);
          setFactTotal(factPage.total);
        }
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          setError(err instanceof Error ? err.message : "世界模型加载失败，请确认后端 8080 已启动");
        }
      });
    return () => {
      cancelled = true;
    };
  }, [authed, fetchEntities, fetchEvents, fetchFacts]);

  /** 简报证据跳转定位：事实加载完成且命中 highlightFactId 时滚动到该事实 */
  useEffect(() => {
    if (!highlightFactId || facts === null) return;
    if (facts.some((fact) => fact.id === highlightFactId)) {
      highlightRef.current?.scrollIntoView({ behavior: "smooth", block: "center" });
    }
  }, [highlightFactId, facts]);

  /** 加载更多（实体）：按已加载条数推导下一页，追加并同步 total */
  const loadMoreEntities = () => {
    if (entities === null || entities.length >= entityTotal || loadingMore !== null) return;
    setLoadingMore("entities");
    const nextPage = Math.floor(entities.length / ENTITY_PAGE_SIZE) + 1;
    fetchEntities(nextPage)
      .then(({ records, total }) => {
        setEntities((prev) => [...(prev ?? []), ...records]);
        setEntityTotal(total);
      })
      .catch((err: unknown) => {
        setError(err instanceof Error ? err.message : "加载更多实体失败");
      })
      .finally(() => setLoadingMore(null));
  };

  /** 加载更多（事实） */
  const loadMoreFacts = () => {
    if (facts === null || facts.length >= factTotal || loadingMore !== null) return;
    setLoadingMore("facts");
    const nextPage = Math.floor(facts.length / FACT_PAGE_SIZE) + 1;
    fetchFacts(nextPage)
      .then(({ records, total }) => {
        setFacts((prev) => [...(prev ?? []), ...records]);
        setFactTotal(total);
      })
      .catch((err: unknown) => {
        setError(err instanceof Error ? err.message : "加载更多事实失败");
      })
      .finally(() => setLoadingMore(null));
  };

  /** 加载更多（事件） */
  const loadMoreEvents = () => {
    if (events === null || events.length >= eventTotal || loadingMore !== null) return;
    setLoadingMore("events");
    const nextPage = Math.floor(events.length / EVENT_PAGE_SIZE) + 1;
    fetchEvents(nextPage)
      .then(({ records, total }) => {
        setEvents((prev) => [...(prev ?? []), ...records]);
        setEventTotal(total);
      })
      .catch((err: unknown) => {
        setError(err instanceof Error ? err.message : "加载更多事件失败");
      })
      .finally(() => setLoadingMore(null));
  };

  /** 进入事件编辑态（契约 6.2）：预填当前值，occurredAt 转 datetime-local 本地值 */
  const startEditEvent = (event: EventItem) => {
    setError(null);
    setNotice(null);
    setEditingEvent({
      id: event.id,
      title: event.title,
      description: event.description ?? "",
      eventType: String(event.eventType),
      occurredAtLocal: toDatetimeLocal(event.occurredAt),
    });
  };

  /** 保存事件编辑：仅提交有变化的字段（契约 6.2 全字段可选） */
  const onSaveEvent = () => {
    if (!editingEvent) return;
    const current = events?.find((item) => item.id === editingEvent.id);
    if (!current) return;
    const patch: Parameters<typeof updateEvent>[1] = {};
    if (editingEvent.title.trim() && editingEvent.title !== current.title) patch.title = editingEvent.title.trim();
    if (editingEvent.description !== (current.description ?? "")) patch.description = editingEvent.description;
    if (editingEvent.eventType && editingEvent.eventType !== String(current.eventType)) patch.eventType = editingEvent.eventType;
    if (editingEvent.occurredAtLocal) {
      const nextIso = new Date(editingEvent.occurredAtLocal).toISOString();
      if (nextIso !== current.occurredAt) patch.occurredAt = nextIso;
    }
    if (Object.keys(patch).length === 0) {
      setEditingEvent(null);
      return;
    }
    setEventBusy(true);
    setError(null);
    updateEvent(editingEvent.id, patch)
      .then((updated) => {
        setEvents((prev) => (prev ?? []).map((item) => (item.id === updated.id ? updated : item)));
        setNotice(`事件已更新：${updated.title}`);
        setEditingEvent(null);
      })
      .catch((err: unknown) => {
        setError(err instanceof Error ? err.message : "事件更新失败");
      })
      .finally(() => setEventBusy(false));
  };

  /** 删除事件（契约 6.2）：二次确认防误删，成功后从列表移除 */
  const onDeleteEvent = (event: EventItem) => {
    if (!window.confirm(`确认删除事件「${event.title}」？删除后不可恢复。`)) return;
    setEventBusy(true);
    setError(null);
    setNotice(null);
    deleteEvent(event.id)
      .then(() => {
        setEvents((prev) => (prev ?? []).filter((item) => item.id !== event.id));
        setEventTotal((prev) => Math.max(0, prev - 1));
        setNotice(`事件已删除：${event.title}`);
      })
      .catch((err: unknown) => {
        setError(err instanceof Error ? err.message : "事件删除失败");
      })
      .finally(() => setEventBusy(false));
  };

  if (!authed) {
    return (
      <div className="space-y-3 text-center">
        <p className="text-sm text-warning">请先登录后查看世界模型</p>
        <Link href="/login" className="inline-block text-sm text-primary hover:underline">
          前往登录 / 注册 →
        </Link>
      </div>
    );
  }

  const onCreate = () => {
    const trimmedName = name.trim();
    if (!trimmedName) return;
    let attributes: Record<string, unknown> = {};
    if (attributesText.trim()) {
      try {
        const parsed = JSON.parse(attributesText) as unknown;
        if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) {
          setError("attributes 需为 JSON 对象，如 {\"amount\": 50000}");
          return;
        }
        attributes = parsed as Record<string, unknown>;
      } catch {
        setError("attributes JSON 格式不合法");
        return;
      }
    }
    setBusy(true);
    setError(null);
    setNotice(null);
    createEntity({ entityType, name: trimmedName, attributes })
      .then((created) => {
        setNotice(`实体已创建：${created.name}（#${created.id}）`);
        setName("");
        setAttributesText("");
        setFormOpen(false);
        // 刷新列表第一页（新实体按创建时间排前），并同步 total
        return fetchEntities(1).then(({ records, total }) => {
          setEntities(records);
          setEntityTotal(total);
        });
      })
      .catch((err: unknown) => {
        // 契约 20104：实体重名，区分提示
        if (err instanceof ApiError && err.code === 20104) {
          setError(`已存在同名实体「${trimmedName}」，请换一个名称或直接复用`);
        } else {
          setError(err instanceof Error ? err.message : "创建实体失败");
        }
      })
      .finally(() => setBusy(false));
  };

  return (
    <div className="space-y-6">
      {error && <p className="text-sm text-danger">{error}</p>}
      {notice && <p className="text-sm text-success">{notice}</p>}

      <section aria-label="实体" className="space-y-3">
        <div className="flex items-center justify-between">
          <h2 className="text-base font-semibold text-content">实体</h2>
          <button
            type="button"
            onClick={() => {
              setFormOpen((prev) => !prev);
              setError(null);
              setNotice(null);
            }}
            className="text-sm text-primary hover:underline"
          >
            {formOpen ? "收起表单" : "+ 创建实体"}
          </button>
        </div>

        {formOpen && (
          <div className="grid gap-3 rounded-xl border border-secondary/10 bg-card p-4 md:grid-cols-3">
            <select
              value={entityType}
              onChange={(e) => setEntityType(e.target.value as EntityType)}
              className="rounded-lg border border-secondary/20 bg-base px-3 py-2 text-sm text-content"
            >
              {ENTITY_TYPE_OPTIONS.map((option) => (
                <option key={option} value={option}>
                  {ENTITY_TYPE_MAP[option]}
                </option>
              ))}
            </select>
            <input
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="实体名称，如：XX基金"
              className="rounded-lg border border-secondary/20 bg-base px-3 py-2 text-sm text-content outline-none focus:border-primary"
            />
            <div className="flex gap-2">
              <input
                value={attributesText}
                onChange={(e) => setAttributesText(e.target.value)}
                placeholder='attributes JSON，如 {"amount": 50000}'
                className="min-w-0 flex-1 rounded-lg border border-secondary/20 bg-base px-3 py-2 text-sm text-content outline-none focus:border-primary"
              />
              <button
                type="button"
                onClick={onCreate}
                disabled={busy || !name.trim()}
                className="shrink-0 rounded-lg bg-primary px-4 py-2 text-sm font-semibold text-primary-foreground disabled:opacity-60"
              >
                创建
              </button>
            </div>
          </div>
        )}

        {entities === null && !error ? (
          <SkeletonRows rows={3} className="h-12 rounded-lg" />
        ) : entities === null ? null : entities.length === 0 ? (
          <p className="rounded-xl border border-secondary/10 bg-card p-4 text-sm text-muted">
            暂无实体：上传资料抽取入库会自动创建，也可手动创建
          </p>
        ) : (
          <div className="overflow-hidden rounded-xl border border-secondary/10">
            <table className="w-full text-left text-sm">
              <thead className="bg-card text-xs text-secondary">
                <tr>
                  <th className="px-4 py-2.5 font-medium">类型</th>
                  <th className="px-4 py-2.5 font-medium">名称</th>
                  <th className="px-4 py-2.5 font-medium">扩展属性</th>
                  <th className="px-4 py-2.5 font-medium">ID</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-secondary/10">
                {entities.map((entity) => (
                  <tr key={entity.id} className="bg-card">
                    <td className="px-4 py-2.5 text-xs text-primary">
                      {ENTITY_TYPE_MAP[entity.entityType as EntityType] ?? entity.entityType}
                    </td>
                    <td className="px-4 py-2.5 text-content">{entity.name}</td>
                    <td className="px-4 py-2.5 text-xs text-secondary">{formatAttributes(entity)}</td>
                    <td className="px-4 py-2.5 text-xs text-muted">#{entity.id}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        {entities !== null && entities.length < entityTotal && (
          <button
            type="button"
            onClick={loadMoreEntities}
            disabled={loadingMore !== null}
            className="w-full rounded-lg border border-secondary/15 bg-card py-2 text-sm text-primary transition-colors hover:bg-card-hover disabled:opacity-60"
          >
            {loadingMore === "entities" ? "正在加载…" : `加载更多实体（已显示 ${entities.length} / ${entityTotal}）`}
          </button>
        )}
      </section>

      <section aria-label="事件" className="space-y-3">
        <h2 className="text-base font-semibold text-content">事件</h2>
        {events === null && !error ? (
          <SkeletonRows rows={3} className="h-16 rounded-xl" />
        ) : events === null ? null : events.length === 0 ? (
          <p className="rounded-xl border border-secondary/10 bg-card p-4 text-sm text-muted">
            暂无事件：上传资料抽取确认入库后，这里会展示可编辑/删除的事件
          </p>
        ) : (
          <ul className="space-y-2">
            {events.map((event) => {
              const editing = editingEvent?.id === event.id;
              return (
                <li key={event.id} className="card-flat rounded-xl p-3">
                  {editing ? (
                    <div className="space-y-2">
                      <div className="flex flex-wrap gap-2">
                        <input
                          value={editingEvent.title}
                          onChange={(e) => setEditingEvent({ ...editingEvent, title: e.target.value })}
                          placeholder="事件标题"
                          className="min-w-0 flex-1 rounded-lg border border-secondary/20 bg-base px-3 py-1.5 text-sm text-content outline-none focus:border-primary"
                        />
                        <select
                          value={editingEvent.eventType}
                          onChange={(e) => setEditingEvent({ ...editingEvent, eventType: e.target.value })}
                          className="rounded-lg border border-secondary/20 bg-base px-2 py-1.5 text-sm text-content"
                        >
                          {EVENT_TYPE_OPTIONS.map((option) => (
                            <option key={option.value} value={option.value}>
                              {option.label}
                            </option>
                          ))}
                        </select>
                      </div>
                      <textarea
                        value={editingEvent.description}
                        onChange={(e) => setEditingEvent({ ...editingEvent, description: e.target.value })}
                        placeholder="描述（可选）"
                        rows={2}
                        className="w-full rounded-lg border border-secondary/20 bg-base px-3 py-1.5 text-sm text-content outline-none focus:border-primary"
                      />
                      <div className="flex flex-wrap items-center gap-2">
                        <input
                          type="datetime-local"
                          value={editingEvent.occurredAtLocal}
                          onChange={(e) => setEditingEvent({ ...editingEvent, occurredAtLocal: e.target.value })}
                          className="rounded-lg border border-secondary/20 bg-base px-2 py-1.5 text-sm text-content"
                        />
                        <div className="ml-auto flex gap-2">
                          <button
                            type="button"
                            onClick={onSaveEvent}
                            disabled={eventBusy || !editingEvent.title.trim()}
                            className="rounded-lg bg-primary px-3 py-1.5 text-xs font-semibold text-primary-foreground disabled:opacity-60"
                          >
                            保存
                          </button>
                          <button
                            type="button"
                            onClick={() => setEditingEvent(null)}
                            disabled={eventBusy}
                            className="rounded-lg border border-secondary/30 px-3 py-1.5 text-xs text-secondary disabled:opacity-60"
                          >
                            取消
                          </button>
                        </div>
                      </div>
                    </div>
                  ) : (
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div className="min-w-0">
                        <p className="truncate text-sm text-content">
                          <span className="mr-2 rounded-full bg-secondary/20 px-2 py-0.5 text-xs text-secondary">
                            {eventTypeLabel(String(event.eventType))}
                          </span>
                          {event.title}
                        </p>
                        <p className="mt-0.5 text-xs text-muted">
                          {formatDateTime(event.occurredAt)}
                          {event.description ? ` · ${event.description}` : ""}
                        </p>
                      </div>
                      <div className="flex shrink-0 items-center gap-2 text-xs">
                        <button
                          type="button"
                          onClick={() => startEditEvent(event)}
                          disabled={eventBusy || editingEvent !== null}
                          className="text-primary transition-colors hover:underline disabled:opacity-50"
                        >
                          编辑
                        </button>
                        <button
                          type="button"
                          onClick={() => onDeleteEvent(event)}
                          disabled={eventBusy || editingEvent !== null}
                          className="text-danger transition-colors hover:underline disabled:opacity-50"
                        >
                          删除
                        </button>
                      </div>
                    </div>
                  )}
                </li>
              );
            })}
          </ul>
        )}
        {events !== null && events.length < eventTotal && (
          <button
            type="button"
            onClick={loadMoreEvents}
            disabled={loadingMore !== null}
            className="w-full rounded-lg border border-secondary/15 bg-card py-2 text-sm text-primary transition-colors hover:bg-card-hover disabled:opacity-60"
          >
            {loadingMore === "events" ? "正在加载…" : `加载更多事件（已显示 ${events.length} / ${eventTotal}）`}
          </button>
        )}
      </section>

      <section aria-label="事实" className="space-y-3">
        <h2 className="text-base font-semibold text-content">最近事实</h2>
        {facts === null && !error ? (
          <SkeletonRows rows={3} className="h-16 rounded-xl" />
        ) : facts === null ? null : facts.length === 0 ? (
          <p className="rounded-xl border border-secondary/10 bg-card p-4 text-sm text-muted">
            暂无事实：上传资料完成抽取后，这里会展示落库的事实（含置信度与可信状态）
          </p>
        ) : (
          <ul className="space-y-2">
            {facts.map((fact) => {
              const status = FACT_STATUS_MAP[fact.factStatus];
              const historyOpen = historyId === fact.id;
              const highlighted = fact.id === highlightFactId;
              return (
                <li
                  key={fact.id}
                  ref={highlighted ? highlightRef : undefined}
                  aria-current={highlighted ? "true" : undefined}
                  className={`card-flat rounded-xl p-3 transition-shadow ${
                    highlighted ? "ring-2 ring-primary/60" : ""
                  }`}
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="min-w-0">
                      <p className="truncate text-sm text-content">
                        <span className="text-secondary">{fact.predicate}</span>：{fact.objectValue}
                        {fact.unit ? ` ${fact.unit}` : ""}
                      </p>
                      <p className="mt-0.5 text-xs text-muted">
                        置信度 {fact.confidence}
                        {fact.evidence ? ` · ${fact.evidence}` : ""}
                      </p>
                    </div>
                    <div className="flex shrink-0 items-center gap-2">
                      <button
                        type="button"
                        onClick={() => void toggleHistory(fact.id)}
                        className="flex items-center gap-1 text-xs text-primary transition-colors hover:underline"
                      >
                        <History size={12} strokeWidth={2} aria-hidden="true" />
                        {historyOpen ? "收起历史" : "历史"}
                      </button>
                      <span className={`rounded-full px-2.5 py-0.5 text-xs ${status?.bg ?? ""} ${status?.text ?? ""}`}>
                        {status?.label ?? fact.factStatus}
                      </span>
                    </div>
                  </div>
                  {historyOpen && (
                    <div className="mt-2 border-t border-secondary/10 pt-2">
                      <FactHistoryBlock history={historyById[fact.id]} />
                    </div>
                  )}
                </li>
              );
            })}
           </ul>
        )}
        {facts !== null && facts.length < factTotal && (
          <button
            type="button"
            onClick={loadMoreFacts}
            disabled={loadingMore !== null}
            className="w-full rounded-lg border border-secondary/15 bg-card py-2 text-sm text-primary transition-colors hover:bg-card-hover disabled:opacity-60"
          >
            {loadingMore === "facts" ? "正在加载…" : `加载更多事实（已显示 ${facts.length} / ${factTotal}）`}
          </button>
        )}
      </section>
    </div>
  );
}