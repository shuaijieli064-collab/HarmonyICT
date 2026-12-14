"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useState } from "react";
import { Menu, X, LogOut } from "lucide-react";
import { cn } from "@/lib/utils";
import { NAV_ITEMS } from "@/lib/constants";
import { navIconOf } from "@/lib/icons";
import ThemeToggle from "@/components/layout/theme-toggle";
import { useIsLoggedIn, useUsername } from "@/hooks/use-auth";
import { logout } from "@/services/auth";

/** 移动端顶部导航（<1024px）：抽屉式菜单——遮罩 + 下滑面板（CSS 动画，不依赖 JS 动画循环），
 * 玻璃固定层（glass-nav）；路由切换/点遮罩自动收起。
 */
export default function MobileNav() {
  const pathname = usePathname();
  const loggedIn = useIsLoggedIn();
  const username = useUsername();
  // openPath 记录「抽屉在哪个路由被打开」；isOpen 由当前路由派生，路由一变自动收起，
  // 无需 effect 内同步 setState（React 19 lint 禁止，避免级联渲染）。
  const [openPath, setOpenPath] = useState<string | null>(null);
  const open = openPath === pathname;
  const toggleOpen = () => setOpenPath((prev) => (prev === pathname ? null : pathname));
  const close = () => setOpenPath(null);
  const current = NAV_ITEMS.find((item) => item.href === pathname);

  /** 抽屉展开时锁定背景滚动 */
  useEffect(() => {
    document.body.style.overflow = open ? "hidden" : "";
    return () => {
      document.body.style.overflow = "";
    };
  }, [open]);

  return (
    // sticky 用内联样式兜底：globals.css 的 .glass-nav{position:relative}（unlayered）会
    // 压过 Tailwind 分层工具类 sticky，导致头部随页面滚走、抽屉锚点错位
    <header
      className="glass-nav sticky top-0 z-40 lg:hidden"
      style={{ position: "sticky", top: 0 }}
    >
      <div className="flex h-14 items-center justify-between px-4">
        <Link href="/" className="text-base font-bold text-primary">
          NEXUS
        </Link>
        <span className="flex-1 pl-3 text-sm text-secondary">
          {current ? current.label : "驾驶舱"}
        </span>
        <ThemeToggle />
        <button
          type="button"
          aria-label={open ? "关闭导航菜单" : "打开导航菜单"}
          aria-expanded={open}
          onClick={toggleOpen}
          className="flex h-11 w-11 items-center justify-center rounded-lg text-secondary transition-transform duration-200 active:scale-90 hover:text-content"
        >
          {open ? (
            <X size={20} strokeWidth={1.75} aria-hidden="true" />
          ) : (
            <Menu size={20} strokeWidth={1.75} aria-hidden="true" />
          )}
        </button>
      </div>

      {/* 抽屉（CSS 动画版）：不用 framer-motion/AnimatePresence——dev 下其 rAF
          动画循环会冻结，抽屉停在 initial 半透明态打不开。CSS 类见 globals.css
          .drawer-overlay-enter/.drawer-panel-enter；收起为直接卸载（无退出动画） */}
      {open && (
        <>
          {/* 遮罩：点击收起 */}
          <div
            onClick={close}
            className="drawer-overlay-enter fixed inset-x-0 top-14 bottom-0 z-30 bg-overlay"
            aria-hidden="true"
          />
          {/* 抽屉面板：下滑展开。用 fixed 锁定视口：
              absolute 相对 sticky header 的定位在该场景下不可靠（曾出现整屉漂移到视口外），
              max-h 改由 top-14/bottom-0 + overflow-y-auto 承担，小屏长菜单可滚动 */}
          <nav className="drawer-panel-enter glass-nav fixed inset-x-0 top-14 bottom-0 z-40 overflow-y-auto border-t border-secondary/10 px-3 py-2">
              {NAV_ITEMS.map((item) => {
                const active = pathname === item.href;
                const Icon = navIconOf(item.href);
                return (
                  <Link
                    key={item.href}
                    href={item.href}
                    onClick={close}
                    className={cn(
                      "mb-1 flex items-center gap-2.5 rounded-lg px-4 py-3 text-sm",
                      active
                        ? "bg-primary/15 text-primary"
                        : "text-secondary hover:bg-card-hover hover:text-content"
                    )}
                  >
                    <Icon size={16} strokeWidth={1.75} className="shrink-0" aria-hidden="true" />
                    {item.label}
                  </Link>
                );
              })}
              {/* 登录态区：与桌面端侧边栏口径一致（用户名 + 退出登录） */}
              <div className="mt-2 border-t border-secondary/10 px-4 py-3">
                {loggedIn ? (
                  <button
                    type="button"
                    onClick={() => {
                      // 调服务端登出（token 入黑名单），finally 内本地登录态必清（auth.ts 语义）
                      close();
                      void logout();
                    }}
                    className="flex items-center gap-1.5 text-sm text-muted transition-colors hover:text-danger"
                  >
                    <LogOut size={15} strokeWidth={1.75} aria-hidden="true" />
                    退出登录{username ? `（${username}）` : ""}
                  </button>
                ) : (
                  <Link
                    href="/login"
                    onClick={close}
                    className="flex items-center gap-1.5 text-sm text-primary hover:underline"
                  >
                    登录 / 注册
                  </Link>
                )}
              </div>
          </nav>
        </>
      )}
    </header>
  );
}
