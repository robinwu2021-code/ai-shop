"use client";
import { useRef, useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { REJECTED_OR_BLOCKED_CODES, commandSlot, pendingCommand, rejectedWith, type CommandStorage } from "@ai-shop/core/pending-command";
import { useAuth } from "@/lib/auth";

// 待确认命令存在浏览器的 localStorage 里：刷新、关掉标签页再回来都还在。规则都在 @ai-shop/core/pending-command。
const browserStorage: CommandStorage = {
  get: (key) => (typeof window === "undefined" ? null : window.localStorage.getItem(key)),
  set: (key, value) => window.localStorage.setItem(key, String(value)),
  remove: (key) => window.localStorage.removeItem(key),
};

/** 存储键：这件事的名字 + 租户 + 当前登录人 + 单号。换人、换单就是另一条，互相看不见 */
export function usePendingKey(name: string, ...parts: string[]): string {
  const username = useAuth((s) => s.username), tenant = useAuth((s) => s.tenantNo);
  return [name, tenant, username, ...parts].map(encodeURIComponent).join(":");
}

/**
 * 一条先落盘再发的命令。`command.begin` 存不进去会抛，调用方不要发请求。
 * `key` 要带上租户、操作员和单号；键变了要让组件重新挂载（给组件设 `key`）。
 */
export function usePendingCommand<T>(key: string) {
  const [{ slot, first }] = useState(() => {
    const slot = commandSlot<T>(browserStorage, () => key, {
      decode: (raw) => { try { return JSON.parse(String(raw)) as T; } catch { return null; } },
    });
    return { slot, first: slot.read() };
  });
  const [pending, show] = useState<T | null>(first);
  const latest = useRef(first);
  const [command] = useState(() => pendingCommand<T>({
    get value() { return latest.current; },
    set value(v) { latest.current = v; show(v); },
  }, slot));
  return [pending, command] as const;
}

/**
 * 后端没有按号查结果的接口、但同号重发不会执行两次的操作：结果没弄清时，用原号原内容再发一次来确认。
 *
 * `rejected` 判哪些错误说明这个号没有做成过。重发时要更严：在认请求号之前就判的拒绝
 * （无权限、额度用完）只说明这一次没执行，第一次可能已经成功。
 */
export function useResendCommand<T, R>(key: string, { send, onDone, rejected = refusedBeforeRun }: {
  send: (command: T) => Promise<R>;
  onDone: (result: R) => void;
  rejected?: (error: unknown, resent: boolean) => boolean;
}) {
  const [pending, command] = usePendingCommand<T>(key);
  const [notSaved, setNotSaved] = useState(false);
  const [sending, setSending] = useState<"first" | "again" | null>(null);
  const run = useMutation({
    mutationFn: ({ sent }: { sent: T; resent: boolean }) => send(sent),
    onSuccess: (result) => { command.clear(); onDone(result); },
    onError: (error, { resent }) => { if (rejected(error, resent)) command.clear(); },
    onSettled: () => setSending(null),
  });
  const start = (sent: T, resent: boolean) => { setSending(resent ? "again" : "first"); run.mutate({ sent, resent }); };
  return {
    // 第一次发、还在等结果时不算「没弄清」
    pending: sending === "first" ? null : pending, notSaved, sending: !!sending, error: run.error, clear: () => { command.clear(); run.reset(); },
    submit(build: () => T) {
      if (sending) return;
      setNotSaved(false);
      let sent: T;
      try {
        // 另一个标签页发过、还没弄清的：先处理那一次，不另发一条
        if (command.restore()) return;
        sent = command.begin(build);
      } catch { setNotSaved(true); return; }
      start(sent, false);
    },
    resend() {
      if (pending && !sending) start(pending, true);
    },
  };
}

const NO_PERMISSION = 10403;
function refusedBeforeRun(error: unknown, resent: boolean): boolean {
  return rejectedWith(REJECTED_OR_BLOCKED_CODES.filter((code) => !resent || code !== NO_PERMISSION))(error);
}
