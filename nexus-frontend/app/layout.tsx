import type { Metadata } from "next";
import SideNav from "@/components/layout/side-nav";
import MobileNav from "@/components/layout/mobile-nav";
import MotionProvider from "@/components/ui/motion-provider";
import ServiceWorkerRegister from "@/components/pwa/service-worker-register";
import "./globals.css";

export const metadata: Metadata = {
  title: "NEXUS · 个人资料智能管家",
  description: "上传资料，AI 抽取结构化事实，构建个人世界模型，主动发现风险，授权生成行动。",
  manifest: "/manifest.json",
  icons: {
    icon: [
      { url: "/icon.svg", type: "image/svg+xml" },
    ],
    apple: [{ url: "/icon.svg" }],
  },
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    <html lang="zh-CN" className="h-full antialiased" suppressHydrationWarning>
      <head>
        {/* 防主题闪烁：SSR 首帧前按 localStorage/系统偏好设置 data-theme */}
        <script
          dangerouslySetInnerHTML={{
            __html: `(function(){try{var t=localStorage.getItem('nexus-theme');if(t!=='light'&&t!=='dark'){t=window.matchMedia('(prefers-color-scheme: light)').matches?'light':'dark';}document.documentElement.setAttribute('data-theme',t);}catch(e){document.documentElement.setAttribute('data-theme','dark');}})();`,
          }}
        />
      </head>
      {/* suppressHydrationWarning：浏览器扩展（暗色模式/翻译类）会在 React 加载前改写 body，
          避免 class 差异触发水合冲突导致页面渲染中断 */}
      <body className="min-h-full" suppressHydrationWarning>
        {/* 环境极光：大尺度光斑缓慢漂移（z-index:-1，不拦截交互） */}
        <div className="aurora" aria-hidden="true" />
        <MotionProvider>
          {/* PWA Service Worker 注册（仅生产构建，dev 下跳过） */}
          <ServiceWorkerRegister />
          <div className="flex min-h-screen">
            <SideNav />
            <div className="flex min-w-0 flex-1 flex-col">
              <MobileNav />
              <main className="mx-auto w-full max-w-6xl flex-1 px-4 py-6 lg:px-8">
                {children}
              </main>
            </div>
          </div>
        </MotionProvider>
      </body>
    </html>
  );
}
