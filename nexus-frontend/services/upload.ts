/* 上传与抽取结果轮询（契约 docs/api-specification.md 4.1/4.2/5.2，已切真实接口）：
 * - 上传 POST /api/v1/sources/upload（multipart），仅落库并返回雪花字符串 sourceId；
 * - 轮询 GET /api/v1/facts?sourceId=<id>&status=active（2s 间隔 / 60s 超时），
 *   超时后查来源详情区分「抽取失败（status=failed）」与「仍在解析」。
 */

import { request, API_BASE_URL } from "@/lib/http";
import { clearAuth, TOKEN_EXPIRED_CODES } from "@/services/auth";
import { UPLOAD_ACCEPT, UPLOAD_MAX_SIZE, UPLOAD_MAX_SIZE_MB } from "@/lib/constants";
import type { Fact } from "@/types";

export type UploadPhase = "uploading" | "extracting";

type ProgressCallback = (progress: number, phase: UploadPhase) => void;

/** 契约 4.2：轮询间隔建议 2s，超时上限 60s */
const POLL_INTERVAL_MS = 2000;
const POLL_TIMEOUT_MS = 60000;

const POLL_PAGE_SIZE = 100;

/** 上传响应（契约 4.1）：sourceId 为后端分配的雪花数字字符串，禁止自造 UUID */
export interface UploadResponse {
  sourceId: string;
  fileName: string;
  mimeType: string;
  fileSize: number;
  status: "pending";
}

/** 客户端预校验（契约 4.1：单文件 ≤ 20MB，pdf/docx/xlsx/txt/md/png/jpg）：
 * 扩展名白名单先行拦截，避免不合规文件上传完才被后端 30102 拒绝。
 */
export function validateUploadFile(file: File): string | null {
  const lowerName = file.name.toLowerCase();
  const allowedExtensions = UPLOAD_ACCEPT.split(",");
  if (!allowedExtensions.some((ext) => lowerName.endsWith(ext))) {
    return `不支持的文件类型「${file.name}」，仅限 pdf / docx / xlsx / txt / md / png / jpg`;
  }
  if (file.size > UPLOAD_MAX_SIZE) {
    return `文件「${file.name}」超过大小上限 ${UPLOAD_MAX_SIZE_MB}MB`;
  }
  if (file.size === 0) {
    return `文件「${file.name}」内容为空`;
  }
  return null;
}

/** 上传超时（毫秒）：大文件弱网兜底，超时后 XHR 中止并给出明确提示 */
const UPLOAD_TIMEOUT_MS = 120000;

/** 契约 4.1：上传 multipart，XHR 实现（fetch 无法上报上传进度） */
function requestUpload(file: File, onProgress: ProgressCallback): Promise<UploadResponse> {
  return new Promise((resolve, reject) => {
    const form = new FormData();
    form.append("file", file);
    const xhr = new XMLHttpRequest();
    xhr.open("POST", new URL("/api/v1/sources/upload", API_BASE_URL));
    xhr.timeout = UPLOAD_TIMEOUT_MS;

    const token = window.localStorage.getItem("nexus_token");
    if (token) xhr.setRequestHeader("Authorization", `Bearer ${token}`);

    xhr.upload.addEventListener("progress", (event) => {
      if (event.lengthComputable) {
        onProgress(Math.round((event.loaded / event.total) * 100), "uploading");
      }
    });
    xhr.addEventListener("load", () => {
      try {
        const envelope = JSON.parse(xhr.responseText) as {
          code: number;
          message: string;
          data: UploadResponse | null;
        };
        if (envelope.code === 0 && envelope.data) {
          resolve(envelope.data);
        } else if (TOKEN_EXPIRED_CODES.has(envelope.code)) {
          // 令牌失效与 http.ts 口径一致：清除本地登录态再抛错
          clearAuth();
          reject(new Error(envelope.message || "登录已失效，请重新登录"));
        } else {
          reject(new Error(envelope.message || "上传失败"));
        }
      } catch {
        reject(new Error(`响应解析失败（HTTP ${xhr.status}）`));
      }
    });
    xhr.addEventListener("error", () => reject(new Error("网络异常，请检查后端服务是否可用")));
    xhr.addEventListener("timeout", () =>
      reject(new Error("上传超时，请检查网络后重试（大文件建议在稳定网络环境上传）"))
    );
    xhr.addEventListener("abort", () => reject(new Error("上传已中止")));
    xhr.send(form);
  });
}

/** 上传文件并返回 sourceId（契约 4.1 + 4.2 第一步） */
export async function uploadFile(file: File, onProgress: ProgressCallback): Promise<string> {
  const invalidReason = validateUploadFile(file);
  if (invalidReason) throw new Error(invalidReason);
  onProgress(0, "uploading");
  const response = await requestUpload(file, onProgress);
  return response.sourceId;
}

/** 分页响应包裹（契约 1 通用约定） */
interface PageEnvelope<T> {
  records: T[];
  total: number;
}

/** 抽取预览（契约 6.1，12-14 增补）：pending_review 来源的待入库内容快照 + 告警 */
export interface ExtractionPreview {
  sourceId: string;
  fileName: string;
  status: "pending_review";
  factsCount: number;
  eventsCount: number;
  facts: Array<{
    subjectType: string;
    subjectName: string;
    predicate: string;
    objectValue: string;
    confidence: number;
  }>;
  events: Array<{
    eventType: string;
    title: string;
    occurredAt: string | null;
    confidence: number;
  }>;
  warnings: string[];
}

/** 抽取确认响应（契约 6.1）：confirm 返回落库条数，discard 返回 0 */
export interface ExtractionConfirmResult {
  sourceId: string;
  status: "parsed";
  factsCreated: number;
  eventsCreated: number;
  warnings: string[];
}

/** 轮询结论：facts=抽取完成有事实 / empty=完成但无事实 / review=待人工确认入库（契约 6.1） */
export type PollOutcome =
  | { kind: "facts"; facts: Fact[] }
  | { kind: "empty" }
  | { kind: "review" };

async function fetchSourceFacts(sourceId: string): Promise<PageEnvelope<Fact>> {
  return request<PageEnvelope<Fact>>("/api/v1/facts", {
    query: { sourceId, status: "active", page: 1, pageSize: POLL_PAGE_SIZE },
  });
}

/** 轮询抽取结果（契约 4.2 第二步 + 6.1 待确认扩展）：
 * sourceId 名下出现 active 事实即完成；来源 parsed 且 0 条事实 → 立即完成（避免干等 60s 误报超时）；
 * pending_review → 抽取完成、等待用户确认入库（前端拉预览弹确认卡片）；
 * failed → 明确失败；超时 → 提示稍后在来源列表查看。
 */
export async function pollExtraction(
  sourceId: string,
  onProgress: ProgressCallback
): Promise<PollOutcome> {
  const deadline = Date.now() + POLL_TIMEOUT_MS;
  while (Date.now() < deadline) {
    const page = await fetchSourceFacts(sourceId);
    if (page.records.length > 0) {
      onProgress(100, "extracting");
      return { kind: "facts", facts: page.records };
    }
    const source = await request<{ status?: string }>(`/api/v1/sources/${sourceId}`);
    if (source.status === "failed") {
      throw new Error("AI 抽取失败，请检查文件内容后重新上传");
    }
    if (source.status === "pending_review") {
      onProgress(100, "extracting");
      return { kind: "review" };
    }
    if (source.status === "parsed") {
      onProgress(100, "extracting");
      return { kind: "empty" };
    }
    onProgress(Math.min(95, Math.round(((POLL_TIMEOUT_MS - (deadline - Date.now())) / POLL_TIMEOUT_MS) * 100)), "extracting");
    await new Promise((resolve) => setTimeout(resolve, POLL_INTERVAL_MS));
  }

  throw new Error("抽取超时，请稍后在来源列表查看状态");
}

/** 抽取预览（契约 6.1）：pending_review 来源的待入库内容与告警 */
export function getExtractionPreview(sourceId: string): Promise<ExtractionPreview> {
  return request<ExtractionPreview>(`/api/v1/sources/${sourceId}/extraction-preview`);
}

/** 来源记录（契约 5.2 来源列表）：用于上传面板持久化展示与 pending_review 恢复确认 */
export interface SourceRecord {
  sourceId: string;
  fileName: string;
  mimeType: string;
  fileSize: number;
  status: "pending" | "parsing" | "parsed" | "pending_review" | "failed";
  createdAt: string;
}

/** 来源分页列表（契约 5.2）：取最近 pageSize 条，供上传面板挂载时恢复待确认来源 */
export async function listSources(pageSize = 20): Promise<SourceRecord[]> {
  const page = await request<PageEnvelope<SourceRecord>>("/api/v1/sources", {
    query: { page: 1, pageSize },
  });
  return page.records;
}

/** 抽取确认/丢弃（契约 6.1）：confirm 落库，discard 丢弃（原文分片保留） */
export function confirmExtraction(
  sourceId: string,
  action: "confirm" | "discard"
): Promise<ExtractionConfirmResult> {
  return request<ExtractionConfirmResult>(`/api/v1/sources/${sourceId}/confirm-extraction`, {
    method: "POST",
    body: { action },
  });
}