"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { motion } from "framer-motion";
import { AuthExpiredError } from "@/lib/http";
import { ASK_QUESTION_MAX_LENGTH } from "@/lib/constants";
import { useIsLoggedIn } from "@/hooks/use-auth";
import { askQuestion } from "@/services/ask";
import AnswerBubble from "@/components/ask/answer-bubble";
import CitationDrawer, { type CitationTarget } from "@/components/ask/citation-drawer";
import { AskEmptyHero, ErrorBubble, LoginPrompt, SendButton, ThinkingBubble } from "@/components/ask/ask-states";
import type { AskResponse } from "@/types";

/** Ask NEXUS 对话面板（最终版冲刺 C-1）：多轮提问 → POST /api/v1/ask → 即时展示带引用的回答。
 * - 对话仅保存在当前页面内存（刷新即清），不做持久化；
 * - 提问串行：上一轮未返回前禁用发送，避免乱序覆盖；
 * - 三态分流在 AnswerBubble / ask-states 内：无证据、失败（可重试/登录引导）、MaaS 降级。
 */

type Turn =
  | { id: number; question: string; status: "thinking" }
  | { id: number; question: string; status: "done"; response: AskResponse }
  | { id: number; question: string; status: "failed"; message: string; authExpired: boolean };

export default function AskPanel() {
  const authed = useIsLoggedIn();
  const [turns, setTurns] = useState<Turn[]>([]);
  const [input, setInput] = useState("");
  const [inputError, setInputError] = useState<string | null>(null);
  const [drawer, setDrawer] = useState<CitationTarget | null>(null);
  const seqRef = useRef(0);
  const aliveRef = useRef(true);
  const endRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    aliveRef.current = true;
    return () => {
      aliveRef.current = false;
    };
  }, []);

  const busy = turns.some((turn) => turn.status === "thinking");

  /** 新一轮出现时滚到底部；尊重减弱动态偏好 */
  useEffect(() => {
    const reduce = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    endRef.current?.scrollIntoView({ block: "end", behavior: reduce ? "auto" : "smooth" });
  }, [turns]);

  const submit = useCallback(
    (raw: string) => {
      const question = raw.trim();
      if (!question || busy) return;
      if (question.length > ASK_QUESTION_MAX_LENGTH) {
        setInputError(`问题请控制在 ${ASK_QUESTION_MAX_LENGTH} 个字符以内`);
        return;
      }
      setInput("");
      setInputError(null);
      const id = ++seqRef.current;
      setTurns((prev) => [...prev, { id, question, status: "thinking" }]);
      askQuestion(question)
        .then((response) => {
          if (aliveRef.current) {
            setTurns((prev) => prev.map((turn) => (turn.id === id ? { ...turn, status: "done", response } : turn)));
          }
        })
        .catch((err: unknown) => {
          if (aliveRef.current) {
            setTurns((prev) =>
              prev.map((turn) =>
                turn.id === id
                  ? {
                      ...turn,
                      status: "failed",
                      message: err instanceof Error ? err.message : "回答生成失败，请稍后重试",
                      authExpired: err instanceof AuthExpiredError,
                    }
                  : turn
              )
            );
          }
        });
    },
    [busy]
  );

  const closeDrawer = useCallback(() => setDrawer(null), []);

  /** Enter 发送、Shift+Enter 换行；输入法合成期间（中文联想确认）不触发发送 */
  const onKeyDown = (event: React.KeyboardEvent<HTMLTextAreaElement>) => {
    if (event.key === "Enter" && !event.shiftKey && !event.nativeEvent.isComposing) {
      event.preventDefault();
      submit(input);
    }
  };

  return (
    <>
      <section
        aria-label="Ask NEXUS 对话"
        className="flex h-[calc(100dvh-11rem)] min-h-[32rem] flex-col overflow-hidden rounded-xl border border-secondary/10 bg-card"
      >
        <div className="flex items-center justify-between border-b border-secondary/10 px-4 py-2 text-xs text-muted sm:px-6">
          <span>回答只基于你本人上传的资料，跨账号不可见</span>
          {turns.length > 0 && (
            <button
              type="button"
              onClick={() => setTurns([])}
              disabled={busy}
              className="text-secondary transition-colors hover:text-content disabled:opacity-50"
            >
              清空对话
            </button>
          )}
        </div>

        {!authed ? (
          <LoginPrompt />
        ) : (
          <>
            <div className="flex-1 space-y-5 overflow-y-auto px-4 py-5 sm:px-6">
              {turns.length === 0 ? (
                <AskEmptyHero onPick={submit} />
              ) : (
                turns.map((turn) => (
                  <motion.div
                    key={turn.id}
                    initial={{ opacity: 0, y: 6 }}
                    animate={{ opacity: 1, y: 0 }}
                    transition={{ duration: 0.24, ease: [0.16, 1, 0.3, 1] }}
                    className="space-y-3"
                  >
                    <div className="flex justify-end">
                      <p className="max-w-[85%] whitespace-pre-wrap rounded-2xl rounded-br-md bg-primary/15 px-4 py-2.5 text-sm text-content">
                        {turn.question}
                      </p>
                    </div>
                    <div className="w-full sm:max-w-[92%]">
                      {turn.status === "thinking" && <ThinkingBubble />}
                      {turn.status === "done" && (
                        <AnswerBubble response={turn.response} onOpenCitation={setDrawer} />
                      )}
                      {turn.status === "failed" && (
                        <ErrorBubble
                          message={turn.message}
                          authExpired={turn.authExpired}
                          onRetry={() => {
                            setTurns((prev) => prev.filter((item) => item.id !== turn.id));
                            submit(turn.question);
                          }}
                        />
                      )}
                    </div>
                  </motion.div>
                ))
              )}
              <div ref={endRef} />
            </div>

            <form
              onSubmit={(event) => {
                event.preventDefault();
                submit(input);
              }}
              className="border-t border-secondary/10 p-3 sm:p-4"
            >
              <div className="flex items-end gap-2 rounded-xl border border-secondary/20 bg-base/60 p-2 transition-colors focus-within:border-primary">
                <textarea
                  value={input}
                  onChange={(event) => {
                    setInput(event.target.value);
                    if (inputError) setInputError(null);
                  }}
                  onKeyDown={onKeyDown}
                  rows={1}
                  maxLength={ASK_QUESTION_MAX_LENGTH + 50}
                  aria-label="输入你的问题"
                  aria-busy={busy}
                  placeholder="问你的资料，如：我的笔记本保修什么时候到期？"
                  className="max-h-32 min-h-10 flex-1 resize-none bg-transparent px-2 py-2 text-sm leading-relaxed text-content outline-none placeholder:text-muted"
                />
                <SendButton disabled={busy || !input.trim()} />
              </div>
              <div className="mt-2 flex items-center justify-between gap-3 text-xs">
                {inputError ? (
                  <span role="alert" className="text-danger">{inputError}</span>
                ) : (
                  <span className="text-muted">Enter 发送 · Shift+Enter 换行</span>
                )}
                <span className="shrink-0 tabular-nums text-muted">
                  {input.length}/{ASK_QUESTION_MAX_LENGTH}
                </span>
              </div>
            </form>
          </>
        )}
      </section>

      <CitationDrawer target={drawer} onClose={closeDrawer} onNavigate={setDrawer} />
    </>
  );
}
