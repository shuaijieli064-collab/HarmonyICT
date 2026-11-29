"use client";

import Link from "next/link";
import { ArrowUp, CloudOff, FileText, RotateCcw, SearchX, TriangleAlert } from "lucide-react";
import { ASK_PRESET_QUESTIONS } from "@/lib/constants";

/** Ask NEXUS 四类状态组件：未登录 / 空对话 / 思考中 / 失败 / 无证据 / 降级。
 * 红线对应：无证据态不输出结论（只展示「没找到」）；降级态明示「未经模型组织」；失败态不白屏、可重试。
 */

export function LoginPrompt() {
  return (
    <div className="flex flex-1 flex-col items-center justify-center gap-3 p-8 text-center">
      <p className="text-sm text-warning">请先登录后使用 Ask NEXUS</p>
      <Link href="/login" className="inline-block text-sm text-primary hover:underline">
        前往登录 / 注册 →
      </Link>
    </div>
  );
}

/** 空对话首页：价值说明 + 10 个预设问题快捷入口 */
export function AskEmptyHero({ onPick }: { onPick: (question: string) => void }) {
  return (
    <div className="mx-auto flex max-w-2xl flex-col items-center gap-5 py-6 text-center">
      <span className="icon-tile !h-14 !w-14 !rounded-2xl" aria-hidden="true">
        <FileText size={26} strokeWidth={1.75} />
      </span>
      <div>
        <h2 className="text-xl font-bold text-content">问你的资料，不翻列表</h2>
        <p className="mt-2 text-sm leading-relaxed text-secondary">
          回答只基于你上传的事实、事件与原文，每条结论都附可点开的引用；
          资料里没有的，NEXUS 会直说「没找到」。
        </p>
      </div>
      <ul className="flex flex-wrap justify-center gap-2" aria-label="预设问题">
        {ASK_PRESET_QUESTIONS.map((question) => (
          <li key={question}>
            <button
              type="button"
              onClick={() => onPick(question)}
              className="rounded-full border border-secondary/15 bg-card px-3.5 py-1.5 text-xs text-secondary transition-colors hover:border-primary/40 hover:text-content"
            >
              {question}
            </button>
          </li>
        ))}
      </ul>
    </div>
  );
}

/** 思考态：检索 + 生成中（骨架行 + 跳动点），aria-live 播报避免屏幕阅读器无反馈 */
export function ThinkingBubble() {
  return (
    <div role="status" aria-live="polite" className="space-y-3">
      <p className="flex items-center gap-2 text-sm text-secondary">
        正在检索你的资料并组织回答
        <span className="flex gap-1" aria-hidden="true">
          {[0, 1, 2].map((dot) => (
            <span
              key={dot}
              className="h-1.5 w-1.5 animate-pulse rounded-full bg-primary"
              style={{ animationDelay: `${dot * 180}ms` }}
            />
          ))}
        </span>
      </p>
      <div className="space-y-2" aria-hidden="true">
        <div className="skeleton h-4 w-11/12 rounded" />
        <div className="skeleton h-4 w-4/5 rounded" />
        <div className="skeleton h-4 w-2/5 rounded" />
      </div>
    </div>
  );
}

/** 失败态：接口异常/网络异常/登录失效，就地重试或引导登录，页面不白屏 */
export function ErrorBubble({
  message,
  authExpired,
  onRetry,
}: {
  message: string;
  authExpired: boolean;
  onRetry: () => void;
}) {
  return (
    <div
      role="alert"
      className="space-y-3 rounded-xl border border-danger/30 bg-danger/10 p-4"
    >
      <p className="flex items-start gap-2 text-sm text-danger">
        <TriangleAlert size={16} strokeWidth={1.75} className="mt-0.5 shrink-0" aria-hidden="true" />
        <span>
          {authExpired ? "登录已失效，请重新登录后再提问。" : "回答生成失败："}
          {!authExpired && <span className="text-secondary">{message}</span>}
        </span>
      </p>
      <div className="flex items-center gap-3 pl-6 text-sm">
        {authExpired ? (
          <Link href="/login" className="text-primary hover:underline">
            前往登录 / 注册 →
          </Link>
        ) : (
          <button
            type="button"
            onClick={onRetry}
            className="inline-flex items-center gap-1.5 rounded-lg bg-danger/15 px-3 py-1.5 font-semibold text-danger transition-colors hover:bg-danger/25"
          >
            <RotateCcw size={13} strokeWidth={2} aria-hidden="true" />
            重试
          </button>
        )}
      </div>
    </div>
  );
}

/** 无证据态：citations 为空（含跨账号问题返回空证据）——只展示「没找到」，不把 answer 当结论渲染 */
export function NoEvidenceCard({ answer }: { answer: string }) {
  return (
    <div className="space-y-3 rounded-xl border border-secondary/15 bg-base/40 p-4" data-ask-notice="no-evidence">
      <p className="flex items-center gap-2 text-sm font-semibold text-content">
        <SearchX size={16} strokeWidth={1.75} className="text-warning" aria-hidden="true" />
        资料中没有找到相关内容
      </p>
      <p className="text-sm leading-relaxed text-secondary">{answer || "资料中没有找到相关内容。"}</p>
      <p className="text-xs text-muted">没有可引用的证据，NEXUS 不会给出结论。</p>
      <Link href="/" className="inline-block text-sm text-primary hover:underline">
        去驾驶舱上传更多资料 →
      </Link>
    </div>
  );
}

/** 降级态：MaaS 异常/超时，后端返回模板回答 + 证据列表（A-5），明示未经模型组织 */
export function DegradedNotice() {
  return (
    <div
      role="status"
      data-ask-notice="degraded"
      className="flex items-start gap-2 rounded-lg border border-warning/30 bg-warning/10 px-3 py-2 text-xs text-warning"
    >
      <CloudOff size={14} strokeWidth={1.75} className="mt-0.5 shrink-0" aria-hidden="true" />
      <span>
        <span className="font-semibold">AI 服务暂时不可用，已切换为模板回答。</span>
        以下内容由检索到的证据直接汇总，未经模型组织。
      </span>
    </div>
  );
}

/** 发送按钮（表单内使用，disabled 由父级控制） */
export function SendButton({ disabled }: { disabled: boolean }) {
  return (
    <button
      type="submit"
      disabled={disabled}
      aria-label="发送问题"
      className="btn-glow flex h-10 w-10 shrink-0 items-center justify-center rounded-lg bg-primary text-primary-foreground disabled:opacity-50"
    >
      <ArrowUp size={18} strokeWidth={2.25} aria-hidden="true" />
    </button>
  );
}
