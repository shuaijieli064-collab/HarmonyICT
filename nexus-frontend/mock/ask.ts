/* Mock 数据：Ask NEXUS 问答（契约 docs/final-version-sprint.md 第 1 节 POST /api/v1/ask）。
 * 仅在 NEXT_PUBLIC_ASK_MOCK=true 时由 services/ask.ts 读取，用于后端接口未就绪前的联调与三态预览
 * （规范 3.3：Mock 集中存放并标注；联调时只替换 services/ 层，组件不感知）。
 * ?preview=empty / degraded / error 分别预览「无证据 / MaaS 降级 / 接口失败」态。
 */

import type { AskResponse, Fact, Source } from "@/types";

const MOCK_TIME = "2026-11-30T10:00:00Z";
const MOCK_SOURCE_ID = "45";
const MOCK_FACT_ID = "123";
const MOCK_SUBJECT_ID = "12";
const MOCK_EVENT_ID = "77";

export type MockPreviewState = "empty" | "degraded" | "error";

/** 从 URL 读取预览态（仅 Mock 模式调用；非浏览器环境返回 null） */
export function readMockPreviewState(): MockPreviewState | null {
  if (typeof window === "undefined") return null;
  const value = new URLSearchParams(window.location.search).get("preview");
  return value === "empty" || value === "degraded" || value === "error" ? value : null;
}

const CITATIONS: AskResponse["citations"] = [
  {
    type: "fact",
    id: MOCK_FACT_ID,
    snippet: "warranty_until=2027-06-01",
    sourceId: MOCK_SOURCE_ID,
    sourceName: "warranty-invoice.pdf",
  },
  {
    type: "source",
    id: "3",
    snippet: "…本机整机保修期 24 个月，自购买日起算，至 2027 年 6 月 1 日止；电池保修 12 个月…",
    sourceId: MOCK_SOURCE_ID,
    sourceName: "warranty-invoice.pdf",
  },
  {
    type: "event",
    id: MOCK_EVENT_ID,
    snippet: "购买笔记本电脑（2025-06-01）",
    sourceId: MOCK_SOURCE_ID,
    sourceName: "warranty-invoice.pdf",
  },
];

/** 正常态：回答正文含 `[sourceId|factId]` 标记，与 B-1 Prompt 模板约定一致 */
export function buildMockAnswer(): AskResponse {
  return {
    answer: `你的笔记本整机保修到期日是 2027-06-01，电池保修已于 2026-06-01 到期 [${MOCK_SOURCE_ID}|${MOCK_FACT_ID}]。这份结论来自你上传的购买发票与保修卡。`,
    confidence: 0.86,
    citations: CITATIONS,
    retrievedAt: MOCK_TIME,
  };
}

/** 降级态：MaaS 不可用，后端用模板回答 + 证据列表兜底（A-5） */
export const MOCK_DEGRADED_ANSWER: AskResponse = {
  answer: "根据你的资料，找到 2 条与问题相关的证据，AI 暂不可用，以下为原始证据摘要：\n1. warranty_until=2027-06-01\n2. 整机保修期 24 个月，至 2027 年 6 月 1 日止",
  confidence: 0.86,
  citations: CITATIONS,
  retrievedAt: MOCK_TIME,
  degraded: true,
};

/** 无证据态：跨账号问题 / 资料中没有找到，citations 为空 */
export const MOCK_EMPTY_ANSWER: AskResponse = {
  answer: "资料中没有找到相关内容。",
  confidence: 0,
  citations: [],
  retrievedAt: MOCK_TIME,
};

/** 事实详情（GET /api/v1/facts/{id}），字段与 mock/extraction.ts 的 Fact 一致 */
export const MOCK_FACT_DETAIL: Fact = {
  id: MOCK_FACT_ID,
  subjectId: MOCK_SUBJECT_ID,
  predicate: "warranty_until",
  objectValue: "2027-06-01",
  valueType: "date",
  unit: null,
  normalizedValue: "2027-06-01",
  evidence: "保修卡显示整机保修至 2027 年 6 月 1 日",
  sourceId: MOCK_SOURCE_ID,
  confidence: 0.92,
  validFrom: "2026-11-30T00:00:00Z",
  validUntil: null,
  status: "active",
  factStatus: "confirmed",
  createdAt: MOCK_TIME,
  updatedAt: MOCK_TIME,
};

/** 来源详情（GET /api/v1/sources/{id}） */
export const MOCK_SOURCE_DETAIL: Source = {
  sourceId: MOCK_SOURCE_ID,
  fileName: "warranty-invoice.pdf",
  mimeType: "application/pdf",
  fileSize: 1048576,
  status: "parsed",
  createdAt: MOCK_TIME,
};

/** Mock 模式下的「原文」内容（真实接口为 GET /api/v1/sources/{id}/content 原始字节） */
export const MOCK_SOURCE_CONTENT = `购买发票 · 笔记本电脑
购买日期：2025-06-01
整机保修期 24 个月，至 2027 年 6 月 1 日止
电池保修 12 个月，至 2026 年 6 月 1 日止`;
