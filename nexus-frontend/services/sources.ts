/* 资料来源服务（契约 docs/api-specification.md 4.4 来源详情 / 4.5 下载直链）：
 * - getSource：来源元信息（文件名/类型/大小/状态）；
 * - getSourceDownloadUrl：契约 4.5 下载直链（云上为 OBS 预签名 GET 直链，短时效免 JWT；
 *   本地为需认证的 content 相对路径）；
 * - downloadSourceFile：优先走 4.5 直链（OBS 免 JWT 直取，不占后端带宽），
 *   local provider 或直链接口失败时回退 content 流式下载（需 Bearer，attachment），组件层签名不变。
 */

import { API_BASE_URL, ApiError, request } from "@/lib/http";
import { ASK_USE_MOCK } from "@/lib/constants";
import { getToken } from "@/services/auth";
import { MOCK_SOURCE_CONTENT, MOCK_SOURCE_DETAIL } from "@/mock/ask";
import type { Source } from "@/types";

/** 契约 4.5 下载直链响应：provider=huawei-obs 时 url 为预签名直链；local 时为后端相对路径 */
export interface SourceDownloadUrl {
  sourceId: string;
  provider: string;
  url: string;
  expiresAt: string | null;
}

/** 来源详情（契约 4.4）；跨账号访问由后端按 user_id 拒绝，这里透传错误 */
export function getSource(sourceId: string): Promise<Source> {
  if (ASK_USE_MOCK) return Promise.resolve(MOCK_SOURCE_DETAIL);
  return request<Source>(`/api/v1/sources/${sourceId}`);
}

/** 下载直链（契约 4.5）：过期后重新调用取新链接即可 */
export function getSourceDownloadUrl(sourceId: string): Promise<SourceDownloadUrl> {
  return request<SourceDownloadUrl>(`/api/v1/sources/${sourceId}/download-url`);
}

function saveBlob(blob: Blob, fileName: string): void {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement("a");
  anchor.href = url;
  anchor.download = fileName;
  document.body.appendChild(anchor);
  anchor.click();
  anchor.remove();
  // 延迟释放，避免浏览器尚未开始下载就 revoke
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/** 下载来源原文：优先契约 4.5 直链（OBS 预签名免 JWT 直取，不占后端带宽）；
 * local provider（url 为需认证相对路径）或直链接口失败时，回退 content 流式下载（fetch + Bearer）。
 * 成功后以 fileName 落盘，组件层签名不变。
 */
export async function downloadSourceFile(sourceId: string, fileName: string): Promise<void> {
  const fallbackName = `source-${sourceId}`;
  if (ASK_USE_MOCK) {
    await new Promise((resolve) => setTimeout(resolve, 300));
    saveBlob(new Blob([MOCK_SOURCE_CONTENT], { type: "text/plain;charset=utf-8" }), `${fallbackName}.txt`);
    return;
  }

  // 优先走直链：仅 OBS 预签名（绝对 URL）才直取；失败不阻断，回退下方流式下载
  try {
    const link = await getSourceDownloadUrl(sourceId);
    if (link.provider === "huawei-obs" && /^https?:\/\//.test(link.url)) {
      const response = await fetch(link.url);
      if (response.ok) {
        saveBlob(await response.blob(), fileName || fallbackName);
        return;
      }
    }
  } catch {
    // 直链接口异常（网络/过期/权限）回退 content 流式下载
  }

  const token = getToken();
  let response: Response;
  try {
    response = await fetch(new URL(`/api/v1/sources/${sourceId}/content`, API_BASE_URL), {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
  } catch {
    throw new ApiError(-1, "网络异常，请检查后端服务是否可用");
  }
  if (!response.ok) {
    throw new ApiError(response.status, `原文下载失败（HTTP ${response.status}）`);
  }
  saveBlob(await response.blob(), fileName || fallbackName);
}
