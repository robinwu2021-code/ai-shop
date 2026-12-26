// @vitest-environment happy-dom
// 广播定时：页面选的是浏览器当地时间，发出去要带时区，否则后端只能猜。
import { act, createElement as h } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, expect, it, vi } from "vitest";

const fns = vi.hoisted(() => ({
  listPushTasks: vi.fn(async () => ({ records: [], total: 0 })),
  estimatePushTask: vi.fn(async () => ({ audienceType: "ALL_APP_USER", count: 1 })),
  createPushTask: vi.fn(async () => ({})),
}));
vi.mock("@/lib/api", () => ({ api: fns }));
vi.mock("@/lib/i18n", () => ({ useI18n: () => ({ locale: "zh", t: (k: string) => k }), useT: () => (k: string) => k }));
vi.mock("@/lib/use-can", () => ({ useCan: () => () => true }));
vi.mock("@/lib/notify", () => ({ notify: { success: vi.fn(), error: vi.fn() } }));

import { BroadcastTab } from "@/app/messages/broadcast-tab";
import { MESSAGES_COPY } from "@/app/messages/copy";

const c = MESSAGES_COPY.zh;
let host: HTMLDivElement, root: Root, client: QueryClient;
beforeEach(async () => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  fns.createPushTask.mockClear();
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  await act(async () => root.render(h(QueryClientProvider, { client }, h(BroadcastTab, { c }))));
  await click(c.bcCreate);
  for (const id of ["bc-name", "bc-title", "bc-body"]) await type(id, "x");
});
afterEach(async () => { await act(async () => root.unmount()); client.clear(); host.remove(); });

async function click(text: string) {
  const b = [...document.querySelectorAll("button")].filter((x) => x.textContent?.trim() === text).at(-1)!;
  await act(async () => b.click());
}
async function type(id: string, value: string) {
  const el = document.getElementById(id) as HTMLInputElement | HTMLTextAreaElement;
  await act(async () => {
    Object.getOwnPropertyDescriptor(Object.getPrototypeOf(el), "value")!.set!.call(el, value);
    el.dispatchEvent(new Event("input", { bubbles: true }));
  });
}
const sent = () => (fns.createPushTask.mock.calls as unknown as { scheduledAt?: string }[][])[0][0].scheduledAt;

it("定时发出去的是带时区的时刻", async () => {
  await type("bc-sched", "2027-01-01T10:00");
  await click(c.bcSubmit);
  expect(sent()).toBe(new Date("2027-01-01T10:00").toISOString());
});
it("不填就是尽快发", async () => {
  await click(c.bcSubmit);
  expect(sent()).toBeUndefined();
});
