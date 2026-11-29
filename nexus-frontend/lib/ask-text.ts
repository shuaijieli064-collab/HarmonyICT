/* Ask NEXUS 回答文本解析与状态判定（纯函数，无副作用）。
 * 契约：Prompt 模板 ask-answer 要求每条结论标注 `[sourceId|factId]`（final-version-sprint.md 1 节实现要点），
 * 前端把该标记渲染为可点引用角标，点开即跳事实详情 / 原文片段。
 * 红线：无引用不输出结论——citations 为空时无论 answer 写了什么，一律按「无证据」态展示。
 */

import type { AskCitation, AskResponse } from "@/types";

export type AnswerSegment =
  | { kind: "text"; text: string }
  | { kind: "marker"; sourceId: string; refId: string; raw: string };

/** `[sourceId|factId]` 形式的引用标记；两侧均为数字（雪花 id 字符串） */
const MARKER_PATTERN = /\[(\d+)\|(\d+)\]/g;

/** 契约原始响应（字段未知，归一化后再交给 UI） */
interface RawAskResponse {
  answer?: unknown;
  confidence?: unknown;
  citations?: unknown;
  retrievedAt?: unknown;
  degraded?: unknown;
}

function normalizeId(value: unknown): string | null {
  return value === null || value === undefined ? null : String(value);
}

/** 容错归一化：契约示例 id 为数字、后端 Long 为字符串，统一转 string 防精度丢失；
 * 缺字段/类型不符时给安全默认值，避免后端边界返回让页面白屏 */
export function normalizeAskResponse(raw: unknown): AskResponse {
  const input = (raw ?? {}) as RawAskResponse;
  const rawCitations = Array.isArray(input.citations) ? input.citations : [];
  const citations: AskCitation[] = rawCitations.map((item) => {
    const citation = (item ?? {}) as Record<string, unknown>;
    return {
      type: typeof citation.type === "string" ? citation.type : "fact",
      id: normalizeId(citation.id) ?? "",
      snippet: typeof citation.snippet === "string" ? citation.snippet : "",
      sourceId: normalizeId(citation.sourceId),
      sourceName: typeof citation.sourceName === "string" ? citation.sourceName : null,
    };
  });
  const parsed = typeof input.confidence === "number" ? input.confidence : Number(input.confidence);
  return {
    answer: typeof input.answer === "string" ? input.answer : "",
    confidence: Number.isFinite(parsed) ? parsed : 0,
    citations,
    retrievedAt: typeof input.retrievedAt === "string" ? input.retrievedAt : new Date().toISOString(),
    degraded: input.degraded === true,
  };
}

/** 把回答正文切成「文本 / 引用标记」片段，保持原顺序 */
export function parseAnswerMarkers(answer: string): AnswerSegment[] {
  const segments: AnswerSegment[] = [];
  let cursor = 0;
  for (const match of answer.matchAll(MARKER_PATTERN)) {
    const index = match.index ?? 0;
    if (index > cursor) segments.push({ kind: "text", text: answer.slice(cursor, index) });
    segments.push({ kind: "marker", sourceId: match[1], refId: match[2], raw: match[0] });
    cursor = index + match[0].length;
  }
  if (cursor < answer.length) segments.push({ kind: "text", text: answer.slice(cursor) });
  return segments;
}

/** 按引用标记定位 citations 中的条目：先按 (sourceId, id) 精确匹配，再退化为仅按 id 匹配；
 * 都没命中返回 -1（角标仍可点开，抽屉按 id 直接拉详情） */
export function findCitationIndex(
  citations: readonly AskCitation[],
  marker: { sourceId: string; refId: string }
): number {
  const exact = citations.findIndex(
    (item) => String(item.sourceId ?? "") === marker.sourceId && item.id === marker.refId
  );
  if (exact >= 0) return exact;
  return citations.findIndex((item) => item.id === marker.refId);
}

export type AskStatus = "answered" | "degraded" | "no-evidence";

/** 回答状态：空证据 → 无证据态；后端标记 degraded → 降级态；否则正常态 */
export function resolveAskStatus(response: AskResponse): AskStatus {
  if (!response.citations || response.citations.length === 0) return "no-evidence";
  if (response.degraded === true) return "degraded";
  return "answered";
}

/** 置信度分档配色（仅展示用途，不参与任何风险结论） */
export function confidenceTone(confidence: number): { text: string; bar: string } {
  if (confidence >= 0.8) return { text: "text-success", bar: "bg-success" };
  if (confidence >= 0.5) return { text: "text-warning", bar: "bg-warning" };
  return { text: "text-danger", bar: "bg-danger" };
}

export function formatConfidence(confidence: number): string {
  const clamped = Math.min(1, Math.max(0, Number.isFinite(confidence) ? confidence : 0));
  return `${Math.round(clamped * 100)}%`;
}

/** ISO 时间 → 本地「MM-DD HH:mm」，解析失败原样返回 */
export function formatRetrievedAt(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  const pad = (value: number) => String(value).padStart(2, "0");
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}
