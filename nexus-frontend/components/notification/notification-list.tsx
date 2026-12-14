"use client";

import { useEffect, useState } from "react";
import Link from "next/link";
import { BellOff } from "lucide-react";
import { NOTIFICATION_CATEGORY_MAP, UNREAD_REFRESH_EVENT } from "@/lib/constants";
import { formatDateTime } from "@/lib/format-time";
import { notificationCategoryIconOf } from "@/lib/icons";
import { cn } from "@/lib/utils";
import { MotionItem, MotionList } from "@/components/ui/motion";
import { isLoggedIn } from "@/services/auth";
import { AuthExpiredError } from "@/lib/http";
import {
  listNotifications,
  markAllNotificationsRead,
  markNotificationRead,
} from "@/services/notifications";
import type { NotificationItem } from "@/types";

/** 通知中心数据区：全部/未读过滤、单条已读、全部已读。
 * 通知由后端定时同步产生（风险 / Agent 动作），本页只做展示与已读流转。
 */

type LoadState =
  | { phase: "loading" }
  | { phase: "error"; message: string; needLogin: boolean }
  | { phase: "ready"; items: NotificationItem[]; total: number; unreadTotal: number };

function formatTime(value: string | null): string {
  return formatDateTime(value);
}

export default function NotificationList() {
  const [state, setState] = useState<LoadState>({ phase: "loading" });
  const [onlyUnread, setOnlyUnread] = useState(false);
  /** 失败重试版本号：+1 触发 effect 重拉 */
  const [refreshKey, setRefreshKey] = useState(0);

  useEffect(() => {
    let cancelled = false;
    const load = async (): Promise<LoadState> => {
      if (!isLoggedIn()) {
        return { phase: "error", message: "请先登录后再查看通知", needLogin: true };
      }
      try {
        const [page, unread] = await Promise.all([
          listNotifications({ page: 1, pageSize: 50, unread: onlyUnread || undefined }),
          listNotifications({ page: 1, pageSize: 1, unread: true }),
        ]);
        return { phase: "ready", items: page.records, total: page.total, unreadTotal: unread.total };
      } catch (err) {
        if (err instanceof AuthExpiredError) {
          return { phase: "error", message: "登录已失效，请重新登录后再查看通知", needLogin: true };
        }
        return {
          phase: "error",
          message: err instanceof Error ? err.message : "通知加载失败，请确认后端 8080 已启动",
          needLogin: false,
        };
      }
    };
    load()
      .then((next) => {
        if (!cancelled) setState(next);
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          setState({
            phase: "error",
            message: err instanceof Error ? err.message : "通知加载失败，请确认后端 8080 已启动",
            needLogin: false,
          });
        }
      });
    return () => {
      cancelled = true;
    };
  }, [onlyUnread, refreshKey]);

  /** 单条已读：乐观更新 + 失败回滚（避免本地与后端不一致，刷新后不回弹）；成功后派发事件让侧边栏徽标即时刷新 */
  const handleRead = async (id: string) => {
    const snapshot = state;
    setState((prev) =>
      prev.phase === "ready"
        ? {
            ...prev,
            items: prev.items.map((item) =>
              item.id === id ? { ...item, read: true, readAt: new Date().toISOString() } : item),
            unreadTotal: Math.max(0, prev.unreadTotal - 1),
          }
        : prev,
    );
    try {
      await markNotificationRead(id);
      window.dispatchEvent(new Event(UNREAD_REFRESH_EVENT));
    } catch {
      setState(snapshot);
    }
  };

  /** 全部已读：同单条口径，失败回滚 */
  const handleReadAll = async () => {
    const snapshot = state;
    setState((prev) =>
      prev.phase === "ready"
        ? { ...prev, items: prev.items.map((item) => ({ ...item, read: true })), unreadTotal: 0 }
        : prev,
    );
    try {
      await markAllNotificationsRead();
      window.dispatchEvent(new Event(UNREAD_REFRESH_EVENT));
    } catch {
      setState(snapshot);
    }
  };

  if (state.phase !== "ready") {
    if (state.phase === "loading") {
      return (
        <section aria-label="通知加载中" className="space-y-3">
          {Array.from({ length: 3 }).map((_, index) => (
            <div key={index} className="skeleton h-24 rounded-xl" />
          ))}
        </section>
      );
    }
    return (
      <section
        aria-label="通知列表"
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
    <section aria-label="通知列表" className="space-y-4">
      <div className="flex items-center justify-between">
        <div className="flex items-center gap-3 text-sm">
          <button
            type="button"
            onClick={() => setOnlyUnread(false)}
            className={cn("rounded-lg px-3 py-1.5 transition-colors",
              !onlyUnread ? "bg-primary/15 text-primary" : "text-secondary hover:bg-card-hover")}
          >
            全部（{state.total}）
          </button>
          <button
            type="button"
            onClick={() => setOnlyUnread(true)}
            className={cn("rounded-lg px-3 py-1.5 transition-colors",
              onlyUnread ? "bg-primary/15 text-primary" : "text-secondary hover:bg-card-hover")}
          >
            未读（{state.unreadTotal}）
          </button>
        </div>
        {state.unreadTotal > 0 && (
          <button
            type="button"
            onClick={handleReadAll}
            className="text-sm text-primary hover:underline"
          >
            全部标记已读
          </button>
        )}
      </div>

      {state.items.length === 0 ? (
        <div className="flex flex-col items-center gap-2 rounded-xl border border-secondary/10 bg-card p-6 text-center">
          <BellOff size={22} strokeWidth={1.5} className="text-muted" aria-hidden="true" />
          <p className="text-sm text-secondary">暂无{onlyUnread ? "未读" : ""}通知</p>
          <p className="text-xs text-muted">系统会在产生新风险或 Agent 完成动作后自动提醒</p>
        </div>
      ) : (
        <MotionList className="space-y-3">
          {state.items.map((item) => {
            const category = NOTIFICATION_CATEGORY_MAP[
              item.category as keyof typeof NOTIFICATION_CATEGORY_MAP
            ] ?? NOTIFICATION_CATEGORY_MAP.system;
            const CategoryIcon = notificationCategoryIconOf(item.category);
            return (
              <MotionItem
                key={item.id}
                className={cn(
                  "card-flat rounded-xl p-4 transition-all duration-200",
                  !item.read && "border-primary/40",
                )}
              >
                <div className="flex items-start justify-between gap-4">
                  <div className="min-w-0 space-y-1.5">
                    <div className="flex items-center gap-2">
                      <span className={cn("flex items-center gap-1 rounded px-2 py-0.5 text-xs", category.bg, category.text)}>
                        <CategoryIcon size={12} strokeWidth={2} aria-hidden="true" />
                        {category.label}
                      </span>
                      <span className={cn("truncate text-sm font-medium", item.read ? "text-secondary" : "text-content")}>
                        {item.title}
                      </span>
                    </div>
                    {item.content && (
                      <p className="text-xs leading-relaxed text-secondary">{item.content}</p>
                    )}
                    <p className="font-mono text-xs text-muted">{formatTime(item.createdAt)}</p>
                  </div>
                  {!item.read && (
                    <button
                      type="button"
                      onClick={() => handleRead(item.id)}
                      className="shrink-0 text-xs text-primary transition-colors hover:underline"
                    >
                      标记已读
                    </button>
                  )}
                </div>
              </MotionItem>
            );
          })}
        </MotionList>
      )}
    </section>
  );
}
