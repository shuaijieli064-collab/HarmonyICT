"use client";

import { useCallback, useEffect, useId, useRef, useState } from "react";
import { X } from "lucide-react";
import { cn, formatSize, generateId } from "@/lib/utils";
import { FACT_STATUS_MAP, UPLOAD_ACCEPT, UPLOAD_MAX_SIZE_MB } from "@/lib/constants";
import {
  confirmExtraction,
  getExtractionPreview,
  listSources,
  pollExtraction,
  uploadFile,
  validateUploadFile,
} from "@/services/upload";
import type { ExtractionPreview, SourceRecord } from "@/services/upload";
import { formatDateTime } from "@/lib/format-time";
import type { Fact, UploadFileItem } from "@/types";

/** 文件上传交互组件：拖拽 + 点击选择 + 两段进度 + 事实结果展示
 * 契约 4.2 异步两步：上传拿 sourceId → 轮询事实（2s 间隔 / 60s 超时），已走 services/upload.ts 真实接口（需先登录）。
 * 契约 6.1（12-14 增补）：抽取完成后进入 pending_review，展示预览卡片（待入库内容 + 告警），
 * 用户确认入库或丢弃后才生效——不再「上传即自动入库」。
 * 异常兜底：白名单/大小预校验拦截、失败原因展示、超时/失败可重试轮询（复用已返回的 sourceId）。
 */
export default function UploadPanel() {
  const dropZoneId = useId();
  const inputRef = useRef<HTMLInputElement>(null);
  const [dragOver, setDragOver] = useState(false);
  const [files, setFiles] = useState<UploadFileItem[]>([]);
  const [results, setResults] = useState<Record<string, Fact[]>>({});
  const [previews, setPreviews] = useState<Record<string, ExtractionPreview | "failed">>({});
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [notice, setNotice] = useState<string | null>(null);
  const [confirming, setConfirming] = useState<string | null>(null);
  /** 契约 6.1 补充（12-14 审计）：持久来源列表——刷新页面后 pending_review 的确认入口不丢失 */
  const [sources, setSources] = useState<SourceRecord[] | null>(null);
  const [sourcePreviews, setSourcePreviews] = useState<Record<string, ExtractionPreview | "failed">>({});
  const [sourceConfirming, setSourceConfirming] = useState<string | null>(null);

  /** 加载最近来源列表（挂载 + nexus:sources-changed 事件时刷新） */
  const refreshSources = useCallback(() => {
    listSources()
      .then((records) => {
        setSources(records);
        // 为每个待确认来源拉预览（正常演示场景最多 1~2 条，量可控）
        for (const record of records) {
          if (record.status === "pending_review") {
            getExtractionPreview(record.sourceId)
              .then((preview) =>
                setSourcePreviews((prev) => ({ ...prev, [record.sourceId]: preview }))
              )
              .catch(() =>
                setSourcePreviews((prev) => ({ ...prev, [record.sourceId]: "failed" }))
              );
          }
        }
      })
      .catch(() => setSources([]));
  }, []);

  useEffect(() => {
    refreshSources();
    const onChanged = () => refreshSources();
    window.addEventListener("nexus:sources-changed", onChanged);
    return () => window.removeEventListener("nexus:sources-changed", onChanged);
  }, [refreshSources]);

  /** 来源列表行的确认/丢弃：成功后刷新列表并提示落库结果 */
  const onSourceConfirm = useCallback(
    (record: SourceRecord, action: "confirm" | "discard") => {
      if (sourceConfirming) return;
      setSourceConfirming(record.sourceId);
      confirmExtraction(record.sourceId, action)
        .then((result) => {
          setNotice(
            action === "confirm"
              ? `已确认入库：${result.factsCreated} 条事实、${result.eventsCreated} 条事件`
              : "已丢弃抽取结果（原文仍可在 Ask NEXUS 中引用）"
          );
        })
        .catch((err: unknown) => {
          setNotice(err instanceof Error ? err.message : "确认操作失败，请重试");
        })
        .finally(() => {
          setSourceConfirming(null);
          refreshSources();
        });
    },
    // refreshSources 稳定（useCallback 无依赖）；列表刷新由其内部完成
    [refreshSources, sourceConfirming]
  );

  /** 全局拦截拖拽默认行为：防止文件拖到上传框之外时浏览器直接打开文件（页面跳走） */
  useEffect(() => {
    const prevent = (e: DragEvent) => e.preventDefault();
    document.addEventListener("dragover", prevent);
    document.addEventListener("drop", prevent);
    return () => {
      document.removeEventListener("dragover", prevent);
      document.removeEventListener("drop", prevent);
    };
  }, []);


  const updateFile = useCallback((id: string, patch: Partial<UploadFileItem>) => {
    setFiles((prev) => prev.map((f) => (f.id === id ? { ...f, ...patch } : f)));
  }, []);

  /** 通知来源列表刷新（sources-panel 监听）：上传落库与抽取结束时各触发一次 */
  const notifySourcesChanged = useCallback(() => {
    if (typeof window !== "undefined") {
      window.dispatchEvent(new CustomEvent("nexus:sources-changed"));
    }
  }, []);

  const pollSource = useCallback(
    (id: string, sourceId: string) => {
      void (async () => {
        try {
          const outcome = await pollExtraction(sourceId, (progress) => {
            updateFile(id, { progress, status: "extracting" });
          });
          if (outcome.kind === "review") {
            // 契约 6.1：抽取完成等待确认入库，拉预览展示确认卡片
            updateFile(id, { status: "review" });
            getExtractionPreview(sourceId)
              .then((preview) => setPreviews((prev) => ({ ...prev, [id]: preview })))
              .catch(() => setPreviews((prev) => ({ ...prev, [id]: "failed" })));
          } else {
            updateFile(id, { status: "done" });
            setResults((prev) => ({ ...prev, [id]: outcome.kind === "facts" ? outcome.facts : [] }));
          }
          setErrors((prev) => {
            const next = { ...prev };
            delete next[id];
            return next;
          });
        } catch (err) {
          updateFile(id, { status: "failed" });
          setErrors((prev) => ({
            ...prev,
            [id]: err instanceof Error ? err.message : "抽取失败，请稍后重试",
          }));
        } finally {
          notifySourcesChanged();
        }
      })();
    },
    [notifySourcesChanged, updateFile]
  );

  /** 契约 6.1：确认入库 / 丢弃抽取结果。成功后条目转为 done 并刷新来源与驾驶舱数据 */
  const onConfirm = useCallback(
    (file: UploadFileItem, action: "confirm" | "discard") => {
      if (!file.sourceId || confirming) return;
      setConfirming(file.id);
      setErrors((prev) => {
        const next = { ...prev };
        delete next[file.id];
        return next;
      });
      confirmExtraction(file.sourceId, action)
        .then((result) => {
          updateFile(file.id, { status: "done" });
          setResults((prev) => ({ ...prev, [file.id]: [] }));
          setNotice(
            action === "confirm"
              ? `已确认入库：${result.factsCreated} 条事实、${result.eventsCreated} 条事件`
              : "已丢弃抽取结果（原文仍可在 Ask NEXUS 中引用）"
          );
        })
        .catch((err: unknown) => {
          setErrors((prev) => ({
            ...prev,
            [file.id]: err instanceof Error ? err.message : "确认操作失败，请重试",
          }));
        })
        .finally(() => {
          setConfirming(null);
          notifySourcesChanged();
        });
    },
    [confirming, notifySourcesChanged, updateFile]
  );


  const startUpload = useCallback(
    (fileList: FileList) => {
      for (const file of Array.from(fileList)) {
        // 客户端预校验：扩展名白名单 + 大小上限（避免上传完才被后端 30102/30103 拒绝）
        // 拦截时也生成失败卡片，让用户明确看到「哪个文件、为何被拒」，而不是凭空消失
        const invalidReason = validateUploadFile(file);
        if (invalidReason) {
          const rejectedId = generateId();
          setFiles((prev) => [
            ...prev,
            { id: rejectedId, name: file.name, size: file.size, progress: 0, status: "failed" },
          ]);
          setErrors((prev) => ({ ...prev, [rejectedId]: invalidReason }));
          continue;
        }
        // 统一走 utils.generateId（randomUUID → getRandomValues → 时间戳三级兜底，覆盖非安全上下文）
        const id = generateId();
        setFiles((prev) => [
          ...prev,
          { id, name: file.name, size: file.size, progress: 0, status: "uploading" },
        ]);
        void (async () => {
          try {
            // 契约 4.2 第一步：上传仅落库，返回雪花数字字符串 sourceId
            const sourceId = await uploadFile(file, (progress, phase) => {
              updateFile(id, { progress, status: phase === "uploading" ? "uploading" : "extracting" });
            });
            updateFile(id, { sourceId });
            notifySourcesChanged();
            // 契约 4.2 第二步：轮询 sourceId 名下事实，出现即抽取完成
            pollSource(id, sourceId);
          } catch (err) {
            updateFile(id, { status: "failed" });
            setErrors((prev) => ({
              ...prev,
              [id]: err instanceof Error ? err.message : "上传失败，请检查后端服务",
            }));
          }
        })();
      }
    },
    [notifySourcesChanged, pollSource, updateFile]
  );

  /** 失败重试：复用已返回的 sourceId 继续轮询（后端仍在异步抽取的场景） */
  const onRetry = (file: UploadFileItem) => {
    if (!file.sourceId) {
      setErrors((prev) => ({ ...prev, [file.id]: "上传未完成，请重新上传该文件" }));
      return;
    }
    setErrors((prev) => {
      const next = { ...prev };
      delete next[file.id];
      return next;
    });
    updateFile(file.id, { status: "extracting", progress: 0 });
    pollSource(file.id, file.sourceId);
  };

  const onDrop = (e: React.DragEvent<HTMLDivElement>) => {
    e.preventDefault();
    setDragOver(false);
    if (e.dataTransfer.files.length > 0) {
      setNotice(null);
      startUpload(e.dataTransfer.files);
    } else {
      // 拖拽文件夹时 dataTransfer.files 为空（目录在 items 中），明确提示而非静默无响应
      setNotice("未识别到文件：暂不支持拖拽文件夹，请拖入或选择单个文件");
    }
  };

  /** 移除已完成/失败的上传条目：清 files/results/errors/previews 四处关联数据（进行中不可移除，避免轮询句柄悬空） */
  const removeFile = (id: string) => {
    setFiles((prev) => prev.filter((item) => item.id !== id));
    setResults((prev) => {
      const next = { ...prev };
      delete next[id];
      return next;
    });
    setPreviews((prev) => {
      const next = { ...prev };
      delete next[id];
      return next;
    });
    setErrors((prev) => {
      const next = { ...prev };
      delete next[id];
      return next;
    });
  };

  const STATUS_TEXT: Record<UploadFileItem["status"], string> = {
    pending: "等待中",
    uploading: "上传中",
    extracting: "AI 抽取中",
    review: "待确认入库",
    done: "已完成",
    failed: "失败",
  };

  /** 契约 5.2 来源状态 → 展示文案（pending_review 行附确认/丢弃入口） */
  const SOURCE_STATUS_TEXT: Record<SourceRecord["status"], string> = {
    pending: "等待抽取",
    parsing: "AI 抽取中",
    parsed: "已入库",
    pending_review: "待确认入库",
    failed: "抽取失败",
  };
  const SOURCE_STATUS_CLASS: Record<SourceRecord["status"], string> = {
    pending: "text-muted",
    parsing: "text-secondary",
    parsed: "text-success",
    pending_review: "text-warning",
    failed: "text-danger",
  };

  return (
    <div className="space-y-4">
      <div
        id={dropZoneId}
        role="button"
        tabIndex={0}
        aria-label="上传资料文件"
        onDragOver={(e) => {
          e.preventDefault();
          setDragOver(true);
        }}
        onDragLeave={() => setDragOver(false)}
        onDrop={onDrop}
        onClick={() => inputRef.current?.click()}
        onKeyDown={(e) => {
          if (e.key === "Enter" || e.key === " ") inputRef.current?.click();
        }}
        className={cn(
          "flex min-h-32 cursor-pointer flex-col items-center justify-center gap-2 rounded-xl border-2 border-dashed p-6 text-center transition-colors",
          dragOver
            ? "border-primary bg-primary/5"
            : "border-secondary/30 bg-card hover:border-primary/60"
        )}
      >
        <p className="text-sm text-content">拖拽文件到此处，或点击选择</p>
        <p className="text-xs text-muted">
          支持 PDF / Word / Excel / TXT / Markdown / 图片（PNG、JPG），单个不超过 {UPLOAD_MAX_SIZE_MB}MB
        </p>
        <input
          ref={inputRef}
          type="file"
          accept={UPLOAD_ACCEPT}
          multiple
          className="hidden"
          onChange={(e) => {
            if (e.target.files && e.target.files.length > 0) startUpload(e.target.files);
            e.target.value = "";
          }}
        />
      </div>


      {notice && <p className="text-sm text-warning">{notice}</p>}

      {/* 持久来源列表：刷新页面后仍可见，pending_review 条目可直接确认/丢弃 */}
      {sources !== null && sources.length > 0 && (
        <div className="space-y-2">
          <p className="text-xs font-semibold text-secondary">我的资料（最近 {sources.length} 条）</p>
          {sources.map((record) => {
            const preview = sourcePreviews[record.sourceId];
            return (
              <div key={record.sourceId} className="rounded-xl border border-secondary/10 bg-card p-4">
                <div className="flex items-center justify-between gap-3">
                  <div className="min-w-0">
                    <p className="truncate text-sm font-semibold text-content">{record.fileName}</p>
                    <p className="text-xs text-muted">
                      {formatSize(record.fileSize)} · {formatDateTime(record.createdAt)}
                    </p>
                  </div>
                  <span className={cn("shrink-0 text-xs", SOURCE_STATUS_CLASS[record.status])}>
                    {SOURCE_STATUS_TEXT[record.status]}
                  </span>
                </div>
                {record.status === "pending_review" && (
                  <div className="mt-3 space-y-3 rounded-lg border border-warning/40 bg-warning/5 p-3">
                    <p className="text-xs font-semibold text-content">
                      上次抽取完成但尚未确认，确认后才会写入你的世界模型：
                      {preview === "failed" ? (
                        <span className="ml-1 font-normal text-danger">预览加载失败，可直接确认或丢弃</span>
                      ) : preview ? (
                        <span className="ml-1 font-normal text-secondary">
                          {preview.factsCount} 条事实 · {preview.eventsCount} 条事件
                        </span>
                      ) : (
                        <span className="ml-1 font-normal text-muted">预览加载中…</span>
                      )}
                    </p>
                    {preview && preview !== "failed" && preview.warnings.length > 0 && (
                      <div className="rounded-md bg-warning/10 p-2">
                        <ul className="space-y-0.5">
                          {preview.warnings.map((warning, index) => (
                            <li key={index} className="text-xs text-warning">{warning}</li>
                          ))}
                        </ul>
                      </div>
                    )}
                    <div className="flex gap-2">
                      <button
                        type="button"
                        onClick={() => onSourceConfirm(record, "confirm")}
                        disabled={sourceConfirming !== null}
                        className="rounded-lg bg-primary px-3 py-1.5 text-xs font-semibold text-primary-foreground disabled:opacity-60"
                      >
                        {sourceConfirming === record.sourceId ? "处理中…" : "确认入库"}
                      </button>
                      <button
                        type="button"
                        onClick={() => onSourceConfirm(record, "discard")}
                        disabled={sourceConfirming !== null}
                        className="rounded-lg border border-secondary/30 px-3 py-1.5 text-xs text-secondary transition-colors hover:bg-card-hover disabled:opacity-60"
                      >
                        丢弃
                      </button>
                    </div>
                  </div>
                )}
              </div>
            );
          })}
        </div>
      )}

      {files.map((file) => {
        const preview = previews[file.id];
        return (
        <div key={file.id} className="rounded-xl border border-secondary/10 bg-card p-4">
          <div className="flex items-center justify-between gap-3">
            <div className="min-w-0">
              <p className="truncate text-sm font-semibold text-content">{file.name}</p>
              <p className="text-xs text-muted">{formatSize(file.size)}</p>
            </div>
            <div className="flex shrink-0 items-center gap-1.5">
              <span
                className={cn(
                  "text-xs",
                  file.status === "failed" && "text-danger",
                  file.status === "done" && "text-success",
                  file.status === "review" && "text-warning"
                )}
              >
                {STATUS_TEXT[file.status]}
              </span>
              {(file.status === "done" || file.status === "failed" || file.status === "review") && (
                <button
                  type="button"
                  onClick={() => removeFile(file.id)}
                  aria-label={`移除 ${file.name}`}
                  title="移除该条目"
                  className="rounded-md p-1 text-muted transition-colors hover:text-danger"
                >
                  <X size={14} strokeWidth={1.75} aria-hidden="true" />
                </button>
              )}
            </div>
          </div>
          {(file.status === "uploading" || file.status === "extracting") && (
            <div className="mt-3 h-1.5 overflow-hidden rounded-full bg-base">
              <div
                className="h-full rounded-full bg-primary transition-all"
                style={{ width: `${file.progress}%` }}
                role="progressbar"
                aria-valuenow={file.progress}
                aria-valuemin={0}
                aria-valuemax={100}
                aria-label={`上传进度：${file.name}`}
              />
            </div>
          )}
          {file.status === "review" && (
            <div className="mt-3 space-y-3 rounded-lg border border-warning/40 bg-warning/5 p-3">
              <p className="text-xs font-semibold text-content">
                AI 抽取完成，确认后才会写入你的世界模型：
                {preview === "failed" ? (
                  <span className="ml-1 font-normal text-danger">预览加载失败，可直接确认或丢弃</span>
                ) : preview ? (
                  <span className="ml-1 font-normal text-secondary">
                    {preview.factsCount} 条事实 · {preview.eventsCount} 条事件
                  </span>
                ) : (
                  <span className="ml-1 font-normal text-muted">预览加载中…</span>
                )}
              </p>
              {preview && preview !== "failed" && (
                <>
                  {preview.facts.length > 0 && (
                    <ul className="space-y-1 text-xs text-secondary">
                      {preview.facts.slice(0, 5).map((fact, index) => (
                        <li key={index} className="truncate">
                          <span className="text-muted">{fact.subjectName}</span>
                          {" "}
                          {fact.predicate}：{fact.objectValue}
                          <span className="ml-1 text-muted">（置信度 {fact.confidence}）</span>
                        </li>
                      ))}
                    </ul>
                  )}
                  {preview.events.length > 0 && (
                    <ul className="space-y-1 text-xs text-secondary">
                      {preview.events.slice(0, 5).map((event, index) => (
                        <li key={index} className="truncate">
                          [事件] {event.title}
                          <span className="ml-1 text-muted">（置信度 {event.confidence}）</span>
                        </li>
                      ))}
                    </ul>
                  )}
                  {preview.warnings.length > 0 && (
                    <div className="rounded-md bg-warning/10 p-2">
                      <p className="text-xs font-semibold text-warning">抽取告警</p>
                      <ul className="mt-1 space-y-0.5">
                        {preview.warnings.map((warning, index) => (
                          <li key={index} className="text-xs text-warning">{warning}</li>
                        ))}
                      </ul>
                    </div>
                  )}
                </>
              )}
              <div className="flex gap-2">
                <button
                  type="button"
                  onClick={() => onConfirm(file, "confirm")}
                  disabled={confirming !== null}
                  className="rounded-lg bg-primary px-3 py-1.5 text-xs font-semibold text-primary-foreground disabled:opacity-60"
                >
                  {confirming === file.id ? "处理中…" : "确认入库"}
                </button>
                <button
                  type="button"
                  onClick={() => onConfirm(file, "discard")}
                  disabled={confirming !== null}
                  className="rounded-lg border border-secondary/30 px-3 py-1.5 text-xs text-secondary transition-colors hover:bg-card-hover disabled:opacity-60"
                >
                  丢弃
                </button>
              </div>
            </div>
          )}
          {errors[file.id] && (
            <div className="mt-3 flex flex-wrap items-center justify-between gap-2 rounded-lg bg-danger/10 p-3">
              <p className="text-xs text-danger">{errors[file.id]}</p>
              {file.status === "failed" && (
                <button
                  type="button"
                  onClick={() => onRetry(file)}
                  className="rounded-lg border border-danger/40 px-2.5 py-1 text-xs text-danger hover:bg-danger/10"
                >
                  重试轮询
                </button>
              )}
            </div>
          )}
          {results[file.id] && (
            <div className="mt-3 space-y-2">
              <p className="text-xs text-secondary">
                抽取完成：<span className="text-content">{results[file.id].length} 条事实</span>
              </p>
              {results[file.id].map((fact) => {
                // 后端返回映射外状态时兜底展示，避免 undefined 取属性导致整页崩溃
                const factStatusMeta =
                  FACT_STATUS_MAP[fact.factStatus] ?? {
                    label: fact.factStatus,
                    text: "text-muted",
                    bg: "bg-secondary/20",
                  };
                return (
                <div key={fact.id} className="rounded-lg bg-base p-3 text-xs leading-relaxed">
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-content">
                      {fact.objectValue}
                      {fact.unit ? ` ${fact.unit}` : ""}
                    </span>
                    <span
                      className={cn(
                        "shrink-0 rounded-full px-2 py-0.5",
                        factStatusMeta.bg,
                        factStatusMeta.text
                      )}
                    >
                      {factStatusMeta.label}
                    </span>
                  </div>
                  <p className="mt-1 text-muted">
                    置信度 {fact.confidence}
                    {fact.evidence ? ` · ${fact.evidence}` : ""}
                  </p>
                </div>
                );
              })}
            </div>
          )}
        </div>
        );
      })}
    </div>
  );
}