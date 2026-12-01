import { request } from "@/lib/http";

/**
 * 主动简报 API（P1-1，契约见 docs/api-specification.md 12.1）。
 * 高亮均带 ruleCode 可回指规则结论；evidence.factId 可跳事实详情。
 */

export type BriefingType = "daily" | "weekly";

export interface BriefingEvidence {
  factId: string;
  snippet: string;
}

export interface BriefingHighlight {
  ruleCode: string;
  level: "high" | "medium" | "low";
  title: string;
  advice: string;
  evidence: BriefingEvidence[];
}

export interface BriefingResponse {
  type: BriefingType;
  generatedAt: string;
  summary: string;
  highlights: BriefingHighlight[];
}

export function getBriefing(type: BriefingType, refresh = false): Promise<BriefingResponse> {
  return request<BriefingResponse>("/api/v1/briefing", { query: { type, refresh } });
}