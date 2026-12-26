"use client";
import { useRef, useState } from "react";
import { commandSlot, pendingCommand, type CommandStorage } from "@ai-shop/core/pending-command";

// 待确认命令存在浏览器的 localStorage 里：刷新、关掉标签页再回来都还在。规则都在 @ai-shop/core/pending-command。
const browserStorage: CommandStorage = {
  get: (key) => (typeof window === "undefined" ? null : window.localStorage.getItem(key)),
  set: (key, value) => window.localStorage.setItem(key, String(value)),
  remove: (key) => window.localStorage.removeItem(key),
};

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
