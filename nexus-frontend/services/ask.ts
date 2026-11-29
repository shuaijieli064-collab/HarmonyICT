/* Ask NEXUS 问答服务（契约 docs/final-version-sprint.md 第 1 节 POST /api/v1/ask）：
 * - 请求 { question }，响应 data 严格为 answer/confidence/citations/retrievedAt（Result<T> 包裹由 http.ts 解析）；
 * - 响应经 lib/ask-text.normalizeAskResponse 归一化后再交给 UI；
 * - NEXT_PUBLIC_ASK_MOCK=true 时走 mock/ask.ts（后端接口未就绪前的先行联调）。
 */

import { ApiError, request } from "@/lib/http";
import { normalizeAskResponse } from "@/lib/ask-text";
import { ASK_USE_MOCK } from "@/lib/constants";
import { MOCK_DEGRADED_ANSWER, MOCK_EMPTY_ANSWER, MOCK_FACT_DETAIL, buildMockAnswer, readMockPreviewState } from "@/mock/ask";
import { getFactDetail } from "@/services/world";
import type { AskResponse, Fact } from "@/types";

const MOCK_LATENCY_MS = 700;

/** Mock 应答：模拟网络延迟；?preview=error 复用网络异常的 ApiError(-1)，与真实失败路径同构 */
async function mockAsk(): Promise<AskResponse> {
  await new Promise((resolve) => setTimeout(resolve, MOCK_LATENCY_MS));
  const preview = readMockPreviewState();
  if (preview === "error") throw new ApiError(-1, "网络异常，请检查后端服务是否可用");
  if (preview === "degraded") return MOCK_DEGRADED_ANSWER;
  if (preview === "empty") return MOCK_EMPTY_ANSWER;
  return buildMockAnswer();
}

/** 提问（POST /api/v1/ask）：返回带引用的回答；接口异常由调用方按失败态处理 */
export async function askQuestion(question: string): Promise<AskResponse> {
  if (ASK_USE_MOCK) return mockAsk();
  const raw = await request<unknown>("/api/v1/ask", { method: "POST", body: { question } });
  return normalizeAskResponse(raw);
}

/** 引用点开事实详情：Mock 模式返回样例事实，真实模式走契约 5.2 GET /api/v1/facts/{id} */
export function getCitedFact(id: string): Promise<Fact> {
  if (ASK_USE_MOCK) return Promise.resolve(MOCK_FACT_DETAIL);
  return getFactDetail(id);
}
