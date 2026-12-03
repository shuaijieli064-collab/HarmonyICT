"use client";

/** 全局错误边界：layout 级渲染异常兜底（必须自带 html/body，不依赖站点布局） */
export default function GlobalError({
  error,
  reset,
}: {
  error: Error & { digest?: string };
  reset: () => void;
}) {
  return (
    <html lang="zh-CN">
      <body
        style={{
          margin: 0,
          minHeight: "100vh",
          display: "flex",
          alignItems: "center",
          justifyContent: "center",
          background: "#09090b",
          color: "#e4e4e7",
          fontFamily: "system-ui, -apple-system, sans-serif",
        }}
      >
        <div role="alert" style={{ textAlign: "center", padding: 24 }}>
          <p style={{ fontSize: 16, fontWeight: 600, color: "#f87171" }}>应用出现异常</p>
          <p style={{ fontSize: 13, color: "#a1a1aa", marginTop: 8 }}>
            {error.message || "页面渲染失败"}
            {error.digest ? `（digest: ${error.digest}）` : ""}
          </p>
          <button
            type="button"
            onClick={reset}
            style={{
              marginTop: 16,
              padding: "8px 16px",
              borderRadius: 8,
              border: "none",
              background: "rgba(248,113,113,0.2)",
              color: "#f87171",
              fontSize: 13,
              fontWeight: 600,
              cursor: "pointer",
            }}
          >
            重试
          </button>
        </div>
      </body>
    </html>
  );
}