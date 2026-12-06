/* 全站常量集中管理，禁止魔法值散落 */

export interface NavItem {
  href: string;
  label: string;
}

/** 九大页面导航，顺序即产品主流程（/ask 为最终版冲刺 P0-1 新增，置于驾驶舱之后） */
export const NAV_ITEMS: readonly NavItem[] = [
  { href: "/", label: "驾驶舱" },
  { href: "/ask", label: "Ask NEXUS" },
  { href: "/world-model", label: "世界模型" },
  { href: "/intelligence-center", label: "情报中心" },
  { href: "/decision-lab", label: "决策实验室" },
  { href: "/agent-center", label: "Agent 中心" },
  { href: "/asset-center", label: "资产中心" },
  { href: "/notifications", label: "通知中心" },
  { href: "/reports", label: "周报" },
] as const;

/** 通知类别 → 展示文案与配色（全站统一语义） */
export const NOTIFICATION_CATEGORY_MAP = {
  risk: { label: "风险提醒", text: "text-warning", bg: "bg-warning/20" },
  agent: { label: "Agent", text: "text-primary", bg: "bg-primary/20" },
  system: { label: "系统", text: "text-secondary", bg: "bg-secondary/20" },
} as const;

/** ECharts 统一配色（与 accent 同源 5 色，饱和度 65-75% 统一曲线；docs/design-system.md 5.5） */
export const CHART_COLORS: readonly string[] = [
  "#6366f1",
  "#a855f7",
  "#60a5fa",
  "#34d399",
  "#fbbf24",
] as const;

/** ECharts 公共样式：坐标轴文字、分割线颜色 */
export const CHART_BASE = {
  axisLabel: { color: "#94A3B8" },
  splitLine: { lineStyle: { color: "rgba(148,163,184,0.15)" } },
} as const;

/** 风险等级 → 展示文案与配色类名（全站统一语义；bg /20 保证玻璃面上辨识度） */
export const RISK_LEVEL_MAP = {
  high: { label: "高风险", text: "text-danger", bg: "bg-danger/20" },
  medium: { label: "需关注", text: "text-warning", bg: "bg-warning/20" },
  low: { label: "正常", text: "text-success", bg: "bg-success/20" },
} as const;

/** Agent 任务状态 → 展示文案与配色（run 枚举 running/succeeded/failed/cancelled 映射见 dashboard-data.tsx） */
export const AGENT_TASK_STATUS_MAP = {
  running: { label: "执行中", text: "text-primary", bg: "bg-primary/20" },
  waiting_auth: { label: "待授权", text: "text-warning", bg: "bg-warning/20" },
  done: { label: "已完成", text: "text-success", bg: "bg-success/20" },
  failed: { label: "失败", text: "text-danger", bg: "bg-danger/20" },
  cancelled: { label: "已取消", text: "text-muted", bg: "bg-secondary/20" },
} as const;

/** 事实可信状态 → 展示文案与配色（factStatus 暂定值，以 B 主笔的 extraction-schema.md 为准） */
export const FACT_STATUS_MAP = {
  confirmed: { label: "已确认", text: "text-success", bg: "bg-success/20" },
  inferred: { label: "推断", text: "text-warning", bg: "bg-warning/20" },
  unverified: { label: "待核实", text: "text-muted", bg: "bg-secondary/20" },
} as const;

/** 实体类型 → 展示文案（契约 5.1：person/asset/event/document/org） */
export const ENTITY_TYPE_MAP = {
  person: "人物",
  asset: "资产",
  event: "事件",
  document: "文档",
  org: "组织",
} as const;

/** 事实生命周期状态 → 展示文案（facts/{id}/history 版本行；未知状态原样展示） */
export const FACT_LIFECYCLE_LABEL: Record<string, string> = {
  active: "当前版本",
  superseded: "已被替代",
  retracted: "已撤回",
};

/** 未读徽标即时刷新事件：通知页标记已读后派发，侧边栏监听后立即拉新（免等 60s 轮询） */
export const UNREAD_REFRESH_EVENT = "nexus-unread-refresh";

/** 允许上传的文件类型与大小上限（契约 docs/api-specification.md 4.1：≤20MB，pdf/docx/xlsx/txt/md/png/jpg） */
export const UPLOAD_ACCEPT = ".pdf,.docx,.xlsx,.txt,.md,.png,.jpg,.jpeg";
export const UPLOAD_MAX_SIZE = 20 * 1024 * 1024;
/** 上传大小上限的展示文案（MB），避免组件层硬编码与常量不同步 */
export const UPLOAD_MAX_SIZE_MB = UPLOAD_MAX_SIZE / (1024 * 1024);
/** Mock 兜底开关：契约暂无对应接口的区块（驾驶舱目标进度/今日行动）是否启用演示数据。
 * 默认关闭（真实联调态，显示占位说明）；演示场景可设 NEXT_PUBLIC_USE_MOCK_DATA=true 开启。
 */
export const USE_MOCK_FALLBACK = process.env.NEXT_PUBLIC_USE_MOCK_DATA === "true";

/** Ask NEXUS Mock 开关：后端 POST /api/v1/ask 未就绪时用 mock/ask.ts 演示问答链路（C-1 先行联调）。
 * 默认关闭（真实接口态）；设 NEXT_PUBLIC_ASK_MOCK=true 开启，开启后支持 ?preview=empty|degraded|error 预览三种状态。
 */
export const ASK_USE_MOCK = process.env.NEXT_PUBLIC_ASK_MOCK === "true";

/** 提问长度上限（字符）：超长问题在输入框就地提示，不发请求 */
export const ASK_QUESTION_MAX_LENGTH = 200;

/** Ask NEXUS 预设问题：覆盖冲刺验收列举的保修/订阅/预算/截止日/证书/任务等场景，作为快捷提问入口。
 * 正式验收清单以 A-6/B-3 产出的「10 个预设问题」为准，届时同步此处文案。 */
export const ASK_PRESET_QUESTIONS: readonly string[] = [
  "我的笔记本保修什么时候到期？",
  "我有哪些订阅？每月各多少钱？",
  "我的月度预算是多少？",
  "最近有哪些截止日期？",
  "我的证书什么时候过期？",
  "我有哪些未完成的任务？",
  "我的保险什么时候需要续费？",
  "我的房租合同什么时候到期？",
  "我最近一笔大额支出是什么？",
  "我的体检报告里有哪些异常指标？",
] as const;

/** 引用类型 → 展示文案（契约 type：fact/source/event；未知类型原样展示） */
export const ASK_CITATION_TYPE_MAP = {
  fact: { label: "事实", text: "text-primary", bg: "bg-primary/15" },
  source: { label: "原文", text: "text-accent", bg: "bg-accent/15" },
  event: { label: "事件", text: "text-secondary", bg: "bg-secondary/15" },
} as const;