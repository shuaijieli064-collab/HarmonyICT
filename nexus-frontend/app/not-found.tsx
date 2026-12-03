import Link from "next/link";

/** 404 页：未知路由兜底，不白屏 */
export default function NotFound() {
  return (
    <section
      aria-label="页面不存在"
      className="flex min-h-64 items-center justify-center rounded-xl border border-secondary/10 bg-card p-6"
    >
      <div className="space-y-3 text-center">
        <p className="text-2xl font-bold text-content">404</p>
        <p className="text-sm text-secondary">这个页面不存在，可能链接已过期</p>
        <Link href="/" className="inline-block text-sm text-primary hover:underline">
          回到驾驶舱 →
        </Link>
      </div>
    </section>
  );
}