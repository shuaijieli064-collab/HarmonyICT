"use client";

import Link from "next/link";
import { RotateCcw, TriangleAlert } from "lucide-react";

/** 全站统一空/错/加载态组件（对齐 docs/design-system.md 与 ask-states.tsx 的口径）：
 * - 未登录：LoginPromptBlock（提示 + 登录链接）
 * - 失败：ErrorNotice（明确出错原因，可就地重试；登录失效时引导重新登录）
 * - 加载：骨架屏（形状匹配布局，复用 globals.css 的 .skeleton 扫光）
 * 红线：失败不白屏、不误导（登录链接只在登录失效时出现）。
 */

/** 未登录提示块：各面板 authed=false 时的统一出口 */
export function LoginPromptBlock({ hint }: { hint: string }) {
  return (
    <div className="space-y-3 text-center">
      <p className="text-sm text-warning">{hint}</p>
      <Link href="/login" className="inline-block text-sm text-primary hover:underline">
        前往登录 / 注册 →
      </Link>
    </div>
  );
}

/** 错误提示块：message + 可选重试；authExpired 时改为登录引导（不误导） */
export function ErrorNotice({
  message,
  onRetry,
  authExpired = false,
  compact = false,
}: {
  message: string;
  onRetry?: () => void;
  authExpired?: boolean;
  compact?: boolean;
}) {
  if (compact) {
    return (
      <div role="alert" className="flex flex-wrap items-center gap-3 rounded-lg bg-danger/15 px-4 py-2 text-sm text-danger">
        <span className="flex min-w-0 items-center gap-1.5">
          <TriangleAlert size={14} strokeWidth={1.75} className="shrink-0" aria-hidden="true" />
          {authExpired ? "登录已失效，请重新登录" : message}
        </span>
        {authExpired ? (
          <Link href="/login" className="text-xs text-primary hover:underline">
            前往登录 / 注册 →
          </Link>
        ) : (
          onRetry && (
            <button
              type="button"
              onClick={onRetry}
              className="inline-flex shrink-0 items-center gap-1 rounded-md bg-danger/15 px-2.5 py-1 text-xs font-semibold text-danger transition-colors hover:bg-danger/25"
            >
              <RotateCcw size={12} strokeWidth={2} aria-hidden="true" />
              重试
            </button>
          )
        )}
      </div>
    );
  }
  return (
    <div
      role="alert"
      className="space-y-3 rounded-xl border border-danger/30 bg-danger/10 p-4"
    >
      <p className="flex items-start gap-2 text-sm text-danger">
        <TriangleAlert size={16} strokeWidth={1.75} className="mt-0.5 shrink-0" aria-hidden="true" />
        <span>{authExpired ? "登录已失效，请重新登录后再试。" : message}</span>
      </p>
      <div className="flex items-center gap-3 pl-6 text-sm">
        {authExpired ? (
          <Link href="/login" className="text-primary hover:underline">
            前往登录 / 注册 →
          </Link>
        ) : (
          onRetry && (
            <button
              type="button"
              onClick={onRetry}
              className="inline-flex items-center gap-1.5 rounded-lg bg-danger/15 px-3 py-1.5 font-semibold text-danger transition-colors hover:bg-danger/25"
            >
              <RotateCcw size={13} strokeWidth={2} aria-hidden="true" />
              重试
            </button>
          )
        )}
      </div>
    </div>
  );
}

/** 骨架行组：rows 行 × 高度 h（Tailwind 任意值由调用方传入，默认单行卡片） */
export function SkeletonRows({
  rows = 3,
  className = "h-16 rounded-xl",
}: {
  rows?: number;
  className?: string;
}) {
  return (
    <div role="status" aria-live="polite" aria-label="加载中" className="space-y-3">
      {Array.from({ length: rows }).map((_, index) => (
        <div key={index} className={`skeleton ${className}`} />
      ))}
    </div>
  );
}