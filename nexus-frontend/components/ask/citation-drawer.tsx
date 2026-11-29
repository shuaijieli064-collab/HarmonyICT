"use client";

import { useEffect, useRef, useState } from "react";
import Link from "next/link";
import { AnimatePresence, motion } from "framer-motion";
import { ChevronRight, Download, X } from "lucide-react";
import { ASK_CITATION_TYPE_MAP, FACT_STATUS_MAP } from "@/lib/constants";
import { formatConfidence } from "@/lib/ask-text";
import { cn, formatSize } from "@/lib/utils";
import { renderCitationTypeIcon } from "@/components/ask/citation-icon";
import { getCitedFact } from "@/services/ask";
import { downloadSourceFile, getSource } from "@/services/sources";
import type { AskCitation, Fact, Source } from "@/types";

/** 引用抽屉：点开回答里的引用后从右侧滑出。
 * - fact  → GET /api/v1/facts/{id} 展示事实详情，可继续跳来源原文 / 世界模型历史版本；
 * - source → 展示原文片段（OBS 分片）并可下载原文；
 * - event → 展示事件片段，引导到世界模型；未知类型只展示片段。
 * 抽屉只读，不触发任何写操作；跨账号 id 由后端按 user_id 拒绝，这里原样展示错误。
 */

export interface CitationTarget {
  /** 命中的引用条目；正文标记未命中 citations 时为 null */
  citation: AskCitation | null;
  /** 标记 `[sourceId|factId]` 的原始 id，用于无 citation 时直接拉详情 */
  sourceId?: string | null;
  refId?: string;
}

type Load<T> =
  | { phase: "loading" }
  | { phase: "error"; message: string }
  | { phase: "ready"; data: T };

const FACT_LIFECYCLE_LABEL: Record<string, string> = {
  active: "生效中",
  superseded: "已被替代",
  retracted: "已撤回",
};

/** 引用类型图标（模块级组件，避免在渲染期按 props 派生组件导致状态重置） */
function CitationTypeIcon({ type, size = 16 }: { type: string; size?: number }) {
  return <>{renderCitationTypeIcon(type, size)}</>;
}

export default function CitationDrawer({
  target,
  onClose,
  onNavigate,
}: {
  target: CitationTarget | null;
  onClose: () => void;
  onNavigate: (next: CitationTarget) => void;
}) {
  /** Esc 关闭 + 打开期间锁定背景滚动 */
  useEffect(() => {
    if (!target) return;
    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    document.body.style.overflow = "hidden";
    return () => {
      window.removeEventListener("keydown", onKey);
      document.body.style.overflow = "";
    };
  }, [target, onClose]);

  return (
    <AnimatePresence>
      {target && (
        <>
          <motion.div
            key="overlay"
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={{ duration: 0.2 }}
            onClick={onClose}
            className="fixed inset-0 z-50 bg-black/50"
            aria-hidden="true"
          />
          <motion.aside
            key="drawer"
            role="dialog"
            aria-modal="true"
            aria-label="引用详情"
            initial={{ opacity: 0, x: 24 }}
            animate={{ opacity: 1, x: 0 }}
            exit={{ opacity: 0, x: 24 }}
            transition={{ duration: 0.22, ease: [0.16, 1, 0.3, 1] }}
            className="glass-panel fixed inset-y-0 right-0 z-50 flex w-full max-w-md flex-col border-l border-secondary/10 shadow-2xl"
          >
            <DrawerHeader target={target} onClose={onClose} />
            <div className="flex-1 overflow-y-auto p-5">
              <DrawerBody
                key={`${target.citation?.type ?? "fact"}-${target.citation?.id ?? target.refId ?? ""}-${target.sourceId ?? ""}`}
                target={target}
                onNavigate={onNavigate}
              />
            </div>
          </motion.aside>
        </>
      )}
    </AnimatePresence>
  );
}

function DrawerHeader({ target, onClose }: { target: CitationTarget; onClose: () => void }) {
  const closeRef = useRef<HTMLButtonElement>(null);
  const type = target.citation?.type ?? "fact";
  const style = ASK_CITATION_TYPE_MAP[type as keyof typeof ASK_CITATION_TYPE_MAP];
  const id = target.citation?.id ?? target.refId ?? "";

  /** 打开后把焦点移到关闭按钮，键盘用户可直接 Esc/Enter 关闭 */
  useEffect(() => {
    closeRef.current?.focus();
  }, []);

  return (
    <header className="flex items-center gap-3 border-b border-secondary/10 px-5 py-4">
      <span className="icon-tile !h-9 !w-9 !rounded-lg" aria-hidden="true">
        <CitationTypeIcon type={type} />
      </span>
      <div className="min-w-0 flex-1">
        <p className="flex flex-wrap items-center gap-1.5 text-sm">
          <span className={cn("rounded px-1.5 py-0.5 text-xs font-medium", style?.bg ?? "bg-secondary/15", style?.text ?? "text-secondary")}>
            {style?.label ?? type}
          </span>
          <span className="font-mono text-content">#{id}</span>
        </p>
        {target.citation?.sourceName && (
          <p className="mt-0.5 truncate text-xs text-muted">{target.citation.sourceName}</p>
        )}
      </div>
      <button
        ref={closeRef}
        type="button"
        onClick={onClose}
        aria-label="关闭引用详情"
        className="flex h-9 w-9 items-center justify-center rounded-lg text-secondary transition-colors hover:bg-card-hover hover:text-content"
      >
        <X size={18} strokeWidth={1.75} aria-hidden="true" />
      </button>
    </header>
  );
}

function DrawerBody({
  target,
  onNavigate,
}: {
  target: CitationTarget;
  onNavigate: (next: CitationTarget) => void;
}) {
  const citation = target.citation;
  const type = citation?.type ?? "fact";
  const id = citation?.id ?? target.refId ?? "";
  const sourceId = citation?.sourceId ?? target.sourceId ?? null;
  const snippet = citation?.snippet ?? "";

  const openSource = (nextSourceId: string, sourceName?: string | null) =>
    onNavigate({
      citation: { type: "source", id: nextSourceId, snippet: "", sourceId: nextSourceId, sourceName: sourceName ?? null },
      sourceId: nextSourceId,
      refId: nextSourceId,
    });

  if (type === "fact") {
    return <FactBlock factId={id} fallbackSourceId={sourceId} onOpenSource={openSource} />;
  }
  if (type === "source") {
    return <SourceBlock sourceId={sourceId ?? id} snippet={snippet} />;
  }
  return (
    <div className="space-y-4">
      <SnippetBlock snippet={snippet} />
      {sourceId && (
        <SourceLinkButton sourceId={sourceId} sourceName={citation?.sourceName ?? null} onOpenSource={openSource} />
      )}
      <WorldModelLink hint="事件与事实的完整上下文可在世界模型中查看" />
    </div>
  );
}

function SnippetBlock({ snippet, title = "原文片段" }: { snippet: string; title?: string }) {
  return (
    <section className="space-y-2">
      <h3 className="text-xs font-semibold text-secondary">{title}</h3>
      <p className="whitespace-pre-wrap rounded-lg border border-secondary/10 bg-base p-3 text-sm leading-relaxed text-content">
        {snippet || "该引用未附带片段内容"}
      </p>
    </section>
  );
}

function WorldModelLink({ hint }: { hint: string }) {
  return (
    <Link
      href="/world-model"
      className="flex items-center justify-between rounded-xl border border-secondary/15 bg-base px-3 py-2.5 text-sm text-primary transition-colors hover:border-primary/40"
    >
      <span>
        <span className="block text-content">{hint}</span>
        <span className="text-xs">在世界模型中查看 →</span>
      </span>
      <ChevronRight size={16} strokeWidth={1.75} className="shrink-0" aria-hidden="true" />
    </Link>
  );
}

function SourceLinkButton({
  sourceId,
  sourceName,
  onOpenSource,
}: {
  sourceId: string;
  sourceName: string | null;
  onOpenSource: (sourceId: string, sourceName?: string | null) => void;
}) {
  return (
    <button
      type="button"
      onClick={() => onOpenSource(sourceId, sourceName)}
      className="flex w-full items-center justify-between rounded-xl border border-secondary/15 bg-base px-3 py-2.5 text-left text-sm transition-colors hover:border-primary/40"
    >
      <span>
        <span className="block text-content">查看来源原文</span>
        <span className="text-xs text-muted">来源 #{sourceId}{sourceName ? ` · ${sourceName}` : ""}</span>
      </span>
      <ChevronRight size={16} strokeWidth={1.75} className="shrink-0 text-primary" aria-hidden="true" />
    </button>
  );
}

/** 事实详情：拉 GET /api/v1/facts/{id}，仅渲染后端真实返回字段 */
function FactBlock({
  factId,
  fallbackSourceId,
  onOpenSource,
}: {
  factId: string;
  fallbackSourceId: string | null;
  onOpenSource: (sourceId: string, sourceName?: string | null) => void;
}) {
  const [load, setLoad] = useState<Load<Fact>>({ phase: "loading" });

  useEffect(() => {
    let cancelled = false;
    getCitedFact(factId)
      .then((fact) => {
        if (!cancelled) setLoad({ phase: "ready", data: fact });
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          setLoad({ phase: "error", message: err instanceof Error ? err.message : "事实详情加载失败" });
        }
      });
    return () => {
      cancelled = true;
    };
  }, [factId]);

  if (load.phase === "loading") {
    return (
      <div className="space-y-2" aria-label="事实详情加载中">
        {Array.from({ length: 6 }).map((_, index) => (
          <div key={index} className="skeleton h-9 rounded-lg" />
        ))}
      </div>
    );
  }
  if (load.phase === "error") {
    return (
      <div role="alert" className="space-y-3 rounded-xl border border-danger/30 bg-danger/10 p-4 text-sm">
        <p className="text-danger">事实详情加载失败</p>
        <p className="text-secondary">{load.message}</p>
        {fallbackSourceId && (
          <SourceLinkButton sourceId={fallbackSourceId} sourceName={null} onOpenSource={onOpenSource} />
        )}
      </div>
    );
  }

  const fact = load.data;
  const status = FACT_STATUS_MAP[fact.factStatus];
  const rows: Array<{ label: string; value: string | null; mono?: boolean; strong?: boolean }> = [
    { label: "谓词", value: fact.predicate, mono: true },
    { label: "值", value: `${fact.objectValue}${fact.unit ? ` ${fact.unit}` : ""}`, strong: true },
    { label: "归一化值", value: fact.normalizedValue, mono: true },
    { label: "证据", value: fact.evidence },
    { label: "置信度", value: formatConfidence(fact.confidence) },
    { label: "生命周期", value: FACT_LIFECYCLE_LABEL[fact.status] ?? fact.status },
    {
      label: "有效期",
      value: `${fact.validFrom.slice(0, 10)} → ${fact.validUntil ? fact.validUntil.slice(0, 10) : "长期"}`,
      mono: true,
    },
    { label: "主体实体", value: `#${fact.subjectId}`, mono: true },
  ];
  const sourceId = fact.sourceId || fallbackSourceId;

  return (
    <div className="space-y-4">
      <dl className="space-y-2 rounded-xl border border-secondary/10 bg-base p-4">
        {rows
          .filter((row) => row.value !== null && row.value !== "")
          .map((row) => (
            <div key={row.label} className="flex flex-wrap gap-x-3 text-sm">
              <dt className="w-16 shrink-0 text-muted">{row.label}</dt>
              <dd className={cn("min-w-0 flex-1 break-all text-content", row.mono && "font-mono text-xs leading-6", row.strong && "font-semibold")}>
                {row.value}
              </dd>
            </div>
          ))}
        <div className="flex flex-wrap gap-x-3 text-sm">
          <dt className="w-16 shrink-0 text-muted">可信状态</dt>
          <dd>
            <span className={cn("rounded-full px-2.5 py-0.5 text-xs", status?.bg ?? "", status?.text ?? "")}>
              {status?.label ?? fact.factStatus}
            </span>
          </dd>
        </div>
      </dl>

      {sourceId && <SourceLinkButton sourceId={sourceId} sourceName={null} onOpenSource={onOpenSource} />}
      <WorldModelLink hint={`事实 #${fact.id} 的历史版本与来源事实`} />
    </div>
  );
}

/** 来源原文：引用片段（若有）+ 来源元信息（契约 4.4，失败不阻断）+ 下载原文 */
function SourceBlock({ sourceId, snippet }: { sourceId: string; snippet: string }) {
  const [meta, setMeta] = useState<Load<Source>>({ phase: "loading" });
  const [downloading, setDownloading] = useState(false);
  const [downloadError, setDownloadError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    getSource(sourceId)
      .then((source) => {
        if (!cancelled) setMeta({ phase: "ready", data: source });
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          setMeta({ phase: "error", message: err instanceof Error ? err.message : "来源详情暂不可用" });
        }
      });
    return () => {
      cancelled = true;
    };
  }, [sourceId]);

  const onDownload = () => {
    setDownloading(true);
    setDownloadError(null);
    downloadSourceFile(sourceId, meta.phase === "ready" ? meta.data.fileName : "")
      .catch((err: unknown) => {
        setDownloadError(err instanceof Error ? err.message : "原文下载失败");
      })
      .finally(() => setDownloading(false));
  };

  const fileName = meta.phase === "ready" ? meta.data.fileName : `来源 #${sourceId}`;

  return (
    <div className="space-y-4">
      {/* 从事实详情跳转而来时没有分片 snippet，此时只展示来源元信息与下载入口 */}
      {snippet && <SnippetBlock snippet={snippet} />}

    <section className="space-y-2" aria-label="来源信息">
      <h3 className="text-xs font-semibold text-secondary">来源</h3>        {meta.phase === "loading" && <div className="skeleton h-16 rounded-lg" />}
        {meta.phase === "error" && <p className="text-xs text-muted">{meta.message}</p>}
        {meta.phase === "ready" && (
          <dl className="space-y-1.5 rounded-xl border border-secondary/10 bg-base p-4 text-sm">
            <div className="flex flex-wrap gap-x-3">
              <dt className="w-16 shrink-0 text-muted">文件名</dt>
              <dd className="min-w-0 flex-1 break-all text-content">{meta.data.fileName}</dd>
            </div>
            <div className="flex flex-wrap gap-x-3">
              <dt className="w-16 shrink-0 text-muted">类型</dt>
              <dd className="text-secondary">{meta.data.mimeType || "-"}</dd>
            </div>
            <div className="flex flex-wrap gap-x-3">
              <dt className="w-16 shrink-0 text-muted">大小</dt>
              <dd className="tabular-nums text-secondary">{formatSize(meta.data.fileSize)}</dd>
            </div>
            <div className="flex flex-wrap gap-x-3">
              <dt className="w-16 shrink-0 text-muted">状态</dt>
              <dd className="text-secondary">{meta.data.status}</dd>
            </div>
          </dl>
        )}
      </section>

      <button
        type="button"
        onClick={onDownload}
        disabled={downloading}
        className="btn-glow flex w-full items-center justify-center gap-2 rounded-lg bg-primary px-4 py-2.5 text-sm font-semibold text-primary-foreground disabled:opacity-60"
      >
        <Download size={15} strokeWidth={2} aria-hidden="true" />
        {downloading ? "正在获取原文…" : `下载原文 · ${fileName}`}
      </button>
      {downloadError && (
        <p role="alert" className="text-xs text-danger">{downloadError}</p>
      )}
      <p className="text-xs text-muted">
        原文来自你上传的资料，仅本人可访问；OBS 预签名直链就绪后将在此处直接预览。
      </p>
    </div>
  );
}
