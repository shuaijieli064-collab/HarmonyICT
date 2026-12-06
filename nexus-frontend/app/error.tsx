"use client";

import Link from "next/link";
import { RotateCcw, TriangleAlert } from "lucide-react";

/** 路由级错误边界：渲染异常兜底，不白屏；可重试（reset 由 Next 注入） */
export default function RouteError({
  error,
  reset,
}: {
  error: Error & { digest?: string };
  reset: () => void;
}) {
  return (
    <section
      role="alert"
      aria-label="页面渲染异常"
      className="flex min-h-64 items-center justify-center rounded-xl border border-danger/30 bg-danger/10 p-6"
    >
      <div className="space-y-4 text-center">
        <TriangleAlert size={28} strokeWidth={1.75} className="mx-auto text-danger" aria-hidden="true" />
        <div className="space-y-1">
          <p className="text-sm font-semibold text-danger">页面出了点问题</p>
          <p className="text-xs text-secondary">
            {error.message || "渲染时发生异常"}
            {error.digest ? `（digest: ${error.digest}）` : ""}
          </p>
        </div>
        <div className="flex items-center justify-center gap-4 text-sm">
          <button
            type="button"
            onClick={reset}
            className="inline-flex items-center gap-1.5 rounded-lg bg-danger/15 px-3 py-1.5 font-semibold text-danger transition-colors hover:bg-danger/25"
          >
            <RotateCcw size={13} strokeWidth={2} aria-hidden="true" />
            重试
          </button>
          <Link href="/" className="text-primary hover:underline">
            回到驾驶舱 →
          </Link>
        </div>
      </div>
    </section>
  );
}