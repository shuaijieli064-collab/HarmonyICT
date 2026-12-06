"use client";

import { useEffect } from "react";

/** PWA Service Worker 注册（仅生产构建）：
 * - dev 下不注册：HMR 热更新与 SW 缓存互斥，会造成改动不生效的假象；
 * - 非安全上下文（http 局域网 IP）浏览器不允许注册，静默跳过；
 * - 注册失败不阻断页面（离线能力降级为无缓存，功能不受影响）。
 */
export default function ServiceWorkerRegister() {
  useEffect(() => {
    if (process.env.NODE_ENV !== "production") return;
    if (typeof window === "undefined" || !("serviceWorker" in navigator)) return;

    const register = () => {
      navigator.serviceWorker.register("/sw.js").catch(() => {
        // 注册失败静默降级（离线缓存不可用，不影响在线功能）
      });
    };
    if (document.readyState === "complete") {
      register();
      return;
    }
    window.addEventListener("load", register, { once: true });
    return () => window.removeEventListener("load", register);
  }, []);

  return null;
}