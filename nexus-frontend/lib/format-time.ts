/**
 * 全站时间格式化统一入口（P1 修复：后端时间戳为 ISO-8601 UTC，带 Z 后缀；
 * 此前各组件裸字符串截取导致按 UTC 展示、与本地时区差 8 小时）。
 * 统一经 Date 解析后按浏览器本地时区输出；解析失败时兜底原样去 T 展示。
 */

function pad(n: number): string {
  return n < 10 ? `0${n}` : String(n);
}

/** 纯日期字符串（YYYY-MM-DD，无时区语义）直接原样返回，避免 Date 按 UTC 解析后偏移 */
function isPureDate(value: string): boolean {
  return /^\d{4}-\d{2}-\d{2}$/.test(value);
}

function fallback(value: string, withSeconds: boolean): string {
  return value.replace("T", " ").slice(0, withSeconds ? 19 : 16);
}

/** ISO 时间戳 → 本地时区 "YYYY-MM-DD HH:mm"（withSeconds 时含秒） */
export function formatDateTime(value: string | null | undefined, withSeconds = false): string {
  if (!value) return "";
  if (isPureDate(value)) return value;
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return fallback(value, withSeconds);
  const base = `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
  return withSeconds ? `${base}:${pad(date.getSeconds())}` : base;
}

/** ISO 时间戳 → 本地时区日期部分 "YYYY-MM-DD"（带时间的输入同样先转本地再取日期） */
export function formatDate(value: string | null | undefined): string {
  if (!value) return "";
  if (isPureDate(value)) return value;
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value.slice(0, 10);
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}
