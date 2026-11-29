/* 资料来源服务（契约 docs/api-specification.md 4.4 来源详情）：
 * - getSource：来源元信息（文件名/类型/大小/状态）；
 * - downloadSourceFile：拉取原文原始字节并触发浏览器下载。
 *   后端 SourceController 已实现 GET /api/v1/sources/{id}/content（需 Bearer，attachment），
 *   该接口尚未写入 api-specification；OBS 预签名 URL 就绪后（冲刺 W-1）由直链替换此处实现，组件层不变。
 */

import { API_BASE_URL, ApiError, request } from "@/lib/http";
import { ASK_USE_MOCK } from "@/lib/constants";
import { getToken } from "@/services/auth";
import { MOCK_SOURCE_CONTENT, MOCK_SOURCE_DETAIL } from "@/mock/ask";
import type { Source } from "@/types";

/** 来源详情（契约 4.4）；跨账号访问由后端按 user_id 拒绝，这里透传错误 */
export function getSource(sourceId: string): Promise<Source> {
  if (ASK_USE_MOCK) return Promise.resolve(MOCK_SOURCE_DETAIL);
  return request<Source>(`/api/v1/sources/${sourceId}`);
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

/** 下载来源原文：走 fetch + Bearer（<a href> 无法携带 token），成功后以 fileName 落盘 */
export async function downloadSourceFile(sourceId: string, fileName: string): Promise<void> {
  const fallbackName = `source-${sourceId}`;
  if (ASK_USE_MOCK) {
    await new Promise((resolve) => setTimeout(resolve, 300));
    saveBlob(new Blob([MOCK_SOURCE_CONTENT], { type: "text/plain;charset=utf-8" }), `${fallbackName}.txt`);
    return;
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
