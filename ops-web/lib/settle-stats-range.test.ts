// @vitest-environment happy-dom
// 经营统计的默认范围按平台业务时区（东八区）取：不管浏览器在哪个时区，都是含当天的 30 天。
import { act, createElement as h } from "react";
import { createRoot } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, expect, it, vi } from "vitest";
const list = vi.hoisted(() => vi.fn());
vi.mock("@/lib/api", () => ({ api: { listSettleStats: list } }));
import { SettleStatsTab } from "@/app/finance/settle-stats-tab";
import { FINANCE_COPY } from "@/app/finance/copy";

const zone = process.env.TZ;
afterEach(() => { vi.useRealTimers(); if (zone === undefined) delete process.env.TZ; else process.env.TZ = zone; });

it.each(["Asia/Taipei", "America/New_York", "UTC"])("%s 的浏览器", async (tz) => {
  Object.assign(globalThis, { IS_REACT_ACT_ENVIRONMENT: true });
  process.env.TZ = tz;
  for (const [now, from, to] of [
    ["2026-12-25T17:00:00Z", "2026-11-27", "2026-12-26"], // 东八区 26 日 01:00，UTC 还是 25 日
    ["2026-12-26T15:59:00Z", "2026-11-27", "2026-12-26"], // 东八区 26 日 23:59
  ]) {
    vi.useFakeTimers({ toFake: ["Date"], now: new Date(now) });
    list.mockReset().mockResolvedValue([]);
    const host = document.createElement("div"), root = createRoot(host);
    await act(async () => root.render(h(QueryClientProvider, { client: new QueryClient() }, h(SettleStatsTab, { c: FINANCE_COPY.zh }))));
    expect(list).toHaveBeenCalledWith({ dim: "STORE", from, to });
    await act(async () => root.unmount());
  }
});
