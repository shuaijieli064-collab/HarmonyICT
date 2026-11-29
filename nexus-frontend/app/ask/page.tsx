import type { Metadata } from "next";
import { MessageSquareText } from "lucide-react";
import AskPanel from "@/components/ask/ask-panel";

export const metadata: Metadata = { title: "Ask NEXUS · NEXUS" };

/** Ask NEXUS 问答页（最终版冲刺 P0-1 / C 前端工单 C-1～C-3）：
 * 自然语言提问个人资料，回答只基于检索到的本人事实/事件/原文，每条结论附可点开的引用。
 */
export default function AskPage() {
  return (
    <div className="space-y-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5">
          <span className="icon-tile"><MessageSquareText size={20} strokeWidth={1.75} aria-hidden="true" /></span>
          <div>
            <h1 className="text-2xl font-bold tracking-wide text-content">Ask NEXUS</h1>
            <p className="mt-1 text-sm text-secondary">直接问你的资料：回答只基于你上传的事实与原文，每条结论附引用</p>
          </div>
        </div>
      </header>
      <AskPanel />
    </div>
  );
}
