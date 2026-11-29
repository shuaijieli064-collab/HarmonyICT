"use client";

import { ChevronRight, Sparkles } from "lucide-react";
import { ASK_CITATION_TYPE_MAP } from "@/lib/constants";
import { renderCitationTypeIcon } from "@/components/ask/citation-icon";
import {
  confidenceTone,
  findCitationIndex,
  formatConfidence,
  formatRetrievedAt,
  parseAnswerMarkers,
  resolveAskStatus,
} from "@/lib/ask-text";
import { DegradedNotice, NoEvidenceCard } from "@/components/ask/ask-states";
import type { CitationTarget } from "@/components/ask/citation-drawer";
import type { AskCitation, AskResponse } from "@/types";

/** 助手回答气泡：状态分流（无证据 / 降级 / 正常）→ 正文引用角标 → 置信度 → 引用列表。
 * 正文中的 `[sourceId|factId]` 标记与下方引用列表都可点开同一个抽屉（事实详情 / 原文片段）。
 */
export default function AnswerBubble({
  response,
  onOpenCitation,
}: {
  response: AskResponse;
  onOpenCitation: (target: CitationTarget) => void;
}) {
  const status = resolveAskStatus(response);
  const tone = confidenceTone(response.confidence);
  const percent = Math.round(Math.min(1, Math.max(0, response.confidence)) * 100);

  return (
    <div className="space-y-3" data-ask-status={status}>
      <div className="flex flex-wrap items-center gap-2 text-xs text-muted">
        <span className="flex items-center gap-1.5 font-semibold text-primary">
          <Sparkles size={13} strokeWidth={2} aria-hidden="true" />
          NEXUS
        </span>
        <span>检索于 {formatRetrievedAt(response.retrievedAt)}</span>
      </div>

      {status === "no-evidence" ? (
        <NoEvidenceCard answer={response.answer} />
      ) : (
        <>
          {status === "degraded" && <DegradedNotice />}

          <p className="whitespace-pre-wrap text-sm leading-relaxed text-content">
            {parseAnswerMarkers(response.answer).map((segment, index) =>
              segment.kind === "text" ? (
                <span key={index}>{segment.text}</span>
              ) : (
                <MarkerChip
                  key={index}
                  matchedIndex={findCitationIndex(response.citations, segment)}
                  onClick={() =>
                    onOpenCitation({
                      citation:
                        findCitationIndex(response.citations, segment) >= 0
                          ? response.citations[findCitationIndex(response.citations, segment)]
                          : null,
                      sourceId: segment.sourceId,
                      refId: segment.refId,
                    })
                  }
                />
              )
            )}
          </p>

          <div className="flex items-center gap-2 text-xs text-secondary">
            <span>置信度</span>
            <span className={`font-semibold tabular-nums ${tone.text}`}>{formatConfidence(response.confidence)}</span>
            <span className="h-1.5 w-24 overflow-hidden rounded-full bg-secondary/20" aria-hidden="true">
              <span className={`block h-full rounded-full ${tone.bar}`} style={{ width: `${percent}%` }} />
            </span>
          </div>

          <section aria-label="引用来源" className="space-y-2">
            <h3 className="text-xs font-semibold text-secondary">引用 · {response.citations.length} 条</h3>
            <ol className="space-y-1.5">
              {response.citations.map((citation, index) => (
                <li key={`${citation.type}-${citation.id}-${index}`}>
                  <CitationRow
                    index={index}
                    citation={citation}
                    onOpen={() => onOpenCitation({ citation, sourceId: citation.sourceId, refId: citation.id })}
                  />
                </li>
              ))}
            </ol>
          </section>
        </>
      )}
    </div>
  );
}

/** 正文内引用角标：命中引用列表（matchedIndex ≥ 0）显示序号，未命中显示 -（仍可点开按 id 拉详情） */
function MarkerChip({ matchedIndex, onClick }: { matchedIndex: number; onClick: () => void }) {
  return (
    <button
      type="button"
      onClick={onClick}
      aria-label={matchedIndex >= 0 ? `查看引用 ${matchedIndex + 1}` : "查看引用"}
      className="mx-0.5 inline-flex h-5 min-w-5 translate-y-[-2px] items-center justify-center rounded-full bg-primary/15 px-1.5 text-[11px] font-semibold text-primary transition-colors hover:bg-primary/30"
    >
      {matchedIndex >= 0 ? matchedIndex + 1 : "•"}
    </button>
  );
}

function CitationRow({
  index,
  citation,
  onOpen,
}: {
  index: number;
  citation: AskCitation;
  onOpen: () => void;
}) {
  const style = ASK_CITATION_TYPE_MAP[citation.type as keyof typeof ASK_CITATION_TYPE_MAP];
  return (
    <button
      type="button"
      onClick={onOpen}
      aria-label={`打开引用 ${index + 1}：${style?.label ?? citation.type} #${citation.id}`}
      className="card-flat flex w-full items-center gap-3 rounded-xl p-3 text-left transition-colors hover:border-primary/40"
    >
      <span className="flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-primary/15 text-[11px] font-semibold text-primary">
        {index + 1}
      </span>
      <span className="min-w-0 flex-1">
        <span className="flex flex-wrap items-center gap-1.5 text-xs">
          <span className={`rounded px-1.5 py-0.5 font-medium ${style?.bg ?? "bg-secondary/15"} ${style?.text ?? "text-secondary"}`}>
            {style?.label ?? citation.type}
          </span>
          <span className="font-mono text-muted">#{citation.id}</span>
          {citation.sourceName && (
            <span className="flex items-center gap-1 text-secondary">
              {renderCitationTypeIcon(citation.type, 11)}
              {citation.sourceName}
            </span>
          )}
        </span>
        <span className="mt-1 line-clamp-2 block text-xs leading-relaxed text-content">{citation.snippet || "（无片段）"}</span>
      </span>
      <ChevronRight size={16} strokeWidth={1.75} className="shrink-0 text-muted" aria-hidden="true" />
    </button>
  );
}
