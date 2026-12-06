"use client";

import Link from "next/link";
import {
  ArrowRight,
  Bot,
  FileText,
  LogIn,
  Network,
  ShieldAlert,
  Sparkles,
  UserPlus,
} from "lucide-react";

/** 未登录欢迎区：产品价值一屏速览 + 登录 CTA（替代此前单调的「请先登录」提示）。
 * 仅静态展示（无数据请求），登录后该区块整体被真实数据面板替换。
 */

/** 核心能力卡片：图标 + 标题 + 一句话说明（对应侧边栏四大主模块） */
const CAPABILITIES = [
  {
    icon: FileText,
    title: "资料上传 · AI 抽取",
    desc: "PDF / Word / Excel / 图片拖入即传，AI 自动抽取结构化事实入库",
    accent: "text-primary",
  },
  {
    icon: Network,
    title: "个人世界模型",
    desc: "实体、事实、事件与来源织成图谱，你的数字世界一图看清",
    accent: "text-accent",
  },
  {
    icon: ShieldAlert,
    title: "风险雷达",
    desc: "规则引擎持续扫描事实，保修到期、订阅续费、证件效期主动提醒",
    accent: "text-warning",
  },
  {
    icon: Bot,
    title: "Agent 授权行动",
    desc: "发现风险 → 生成行动建议 → 你授权后执行并留痕，全程可审计",
    accent: "text-success",
  },
] as const;

/** 数据流五步链路：让「上传什么 → 得到什么」一眼看懂 */
const PIPELINE = ["上传资料", "AI 抽取", "构建模型", "发现风险", "授权行动"] as const;

export default function WelcomeHero() {
  return (
    <section aria-label="欢迎" className="space-y-8">
      {/* Hero：渐变标题 + 双 CTA */}
      <div className="card-elevated relative overflow-hidden rounded-2xl px-6 py-10 text-center sm:px-10 sm:py-14">
        {/* 角标光晕（克制的静态点缀，不与背景极光抢焦点） */}
        <div
          aria-hidden="true"
          className="pointer-events-none absolute -top-24 left-1/2 h-48 w-96 -translate-x-1/2 rounded-full bg-primary/10 blur-3xl"
        />
        <p className="relative inline-flex items-center gap-1.5 rounded-full border border-secondary/15 bg-base px-3 py-1 text-xs text-secondary">
          <Sparkles size={12} strokeWidth={2} aria-hidden="true" />
          华为 ICT 创新赛 · 赛题 1 参赛作品
        </p>
        <h2 className="relative mt-4 text-3xl font-bold tracking-wide sm:text-4xl">
          <span className="gradient-text">把散落的个人资料，变成会主动提醒你的世界模型</span>
        </h2>
        <p className="relative mx-auto mt-3 max-w-xl text-sm leading-relaxed text-secondary sm:text-base">
          上传合同、账单、证书等资料，AI 抽取关键事实，构建属于你的个人世界模型；
          风险雷达持续扫描，Agent 在你的授权下生成并执行行动。
        </p>
        <div className="relative mt-6 flex flex-wrap items-center justify-center gap-3">
          <Link
            href="/login"
            className="btn-glow inline-flex items-center gap-2 rounded-lg bg-primary px-5 py-2.5 text-sm font-semibold text-on-primary transition-transform hover:scale-[1.02]"
          >
            <LogIn size={15} strokeWidth={2} aria-hidden="true" />
            登录开始体验
          </Link>
          <Link
            href="/login?mode=register"
            className="inline-flex items-center gap-2 rounded-lg border border-secondary/20 bg-card px-5 py-2.5 text-sm font-semibold text-content transition-colors hover:bg-card-hover"
          >
            <UserPlus size={15} strokeWidth={2} aria-hidden="true" />
            注册新账号
          </Link>
        </div>
      </div>

      {/* 数据流五步链路 */}
      <div className="card-flat rounded-2xl px-4 py-5 sm:px-6">
        <p className="mb-4 text-center text-xs font-medium text-muted">工作原理 · 五步闭环</p>
        <ol className="flex flex-wrap items-center justify-center gap-x-1 gap-y-2 sm:gap-x-2">
          {PIPELINE.map((step, index) => (
            <li key={step} className="flex items-center gap-1 sm:gap-2">
              <span className="flex items-center gap-1.5 rounded-full border border-secondary/15 bg-base px-3 py-1.5 text-xs text-content">
                <span className="font-mono text-[10px] text-muted">{index + 1}</span>
                {step}
              </span>
              {index < PIPELINE.length - 1 && (
                <ArrowRight size={12} strokeWidth={2} className="shrink-0 text-muted" aria-hidden="true" />
              )}
            </li>
          ))}
        </ol>
      </div>

      {/* 四大能力卡片 */}
      <div className="grid gap-4 sm:grid-cols-2">
        {CAPABILITIES.map((item) => {
          const Icon = item.icon;
          return (
            <div key={item.title} className="card-flat group rounded-xl p-5 transition-colors hover:bg-card-hover">
              <div className="flex items-start gap-3">
                <span className={`icon-tile ${item.accent}`}>
                  <Icon size={18} strokeWidth={1.75} aria-hidden="true" />
                </span>
                <div className="min-w-0">
                  <h3 className="text-sm font-semibold text-content">{item.title}</h3>
                  <p className="mt-1.5 text-xs leading-relaxed text-secondary">{item.desc}</p>
                </div>
              </div>
            </div>
          );
        })}
      </div>

      {/* 底部引导：上传区就在下方，登录后即可试 */}
      <p className="text-center text-xs text-muted">
        已有账号？登录后页面下方即可直接上传资料，亲自跑一遍抽取链路 →
      </p>
    </section>
  );
}