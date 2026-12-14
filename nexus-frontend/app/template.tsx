"use client";

import type { ReactNode } from "react";

/** 路由级过渡：template.tsx 在每次导航时重新挂载，页面内容淡入+上滑进入。
 * 用 CSS 动画而非 framer-motion：motion.div 的 initial={{opacity:0}} 会随 SSR 输出，
 * 内容可见性完全依赖 JS 动画循环；动画一旦不跑（dev/HMR、后台标签页 rAF 节流）整页白屏。
 * CSS 动画首次绘制必然执行，见 globals.css 的 .route-enter。
 */
export default function Template({ children }: { children: ReactNode }) {
  return <div className="route-enter">{children}</div>;
}
