/* NEXUS PWA Service Worker（手写零依赖）：
 * - 静态资源（带 hash 的构建产物/图标/字体）cache-first；
 * - 导航请求 network-first，离线回 offline.html 兜底页；
 * - API（/api/）与跨域请求（含 OBS/后端）一律放行不缓存（数据实时 + 鉴权安全）。
 * 注意：dev 模式不注册（HMR 与 SW 缓存互斥），仅生产构建生效。
 */
const CACHE_VERSION = "nexus-static-v1";
const OFFLINE_URL = "/offline.html";
const PRECACHE_URLS = [OFFLINE_URL, "/icon.svg", "/manifest.json"];

self.addEventListener("install", (event) => {
  event.waitUntil(
    caches
      .open(CACHE_VERSION)
      .then((cache) => cache.addAll(PRECACHE_URLS))
      .then(() => self.skipWaiting())
  );
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((keys) => Promise.all(keys.filter((key) => key !== CACHE_VERSION).map((key) => caches.delete(key))))
      .then(() => self.clients.claim())
  );
});

self.addEventListener("fetch", (event) => {
  const { request } = event;
  if (request.method !== "GET") return;
  const url = new URL(request.url);
  // 跨域（OBS 预签名直链、后端 API）与本站 API 均不拦截：保证数据实时与鉴权语义
  if (url.origin !== self.location.origin) return;
  if (url.pathname.startsWith("/api/")) return;

  // 静态资源：cache-first，未命中再取网络并回填（构建产物带 hash，可安全长缓存）
  if (url.pathname.startsWith("/_next/static/") || /\.(?:svg|png|ico|woff2?)$/.test(url.pathname)) {
    event.respondWith(
      caches.match(request).then(
        (cached) =>
          cached ||
          fetch(request).then((response) => {
            if (response.ok) {
              const copy = response.clone();
              caches.open(CACHE_VERSION).then((cache) => cache.put(request, copy));
            }
            return response;
          })
      )
    );
    return;
  }

  // 导航请求：network-first，离线时回兜底页
  if (request.mode === "navigate") {
    event.respondWith(
      fetch(request).catch(() =>
        caches.match(OFFLINE_URL).then((cached) => cached || Response.error())
      )
    );
  }
});