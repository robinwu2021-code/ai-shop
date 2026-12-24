// @vitest-environment happy-dom
// 停用任务要先确认：停掉关单这类任务不报错，后果是库存从那一刻起不再释放。
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { act, createElement as h } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
const s = vi.hoisted(() => ({ disable: vi.fn(async () => undefined), enable: vi.fn(async () => undefined), trigger: vi.fn(async () => undefined), enabled: true }));
vi.mock("@/lib/api", () => ({ api: {
  listJobs: async () => [{ jobName: "close-order", displayName: "关单", cron: "0 * * * * *", enabled: s.enabled, manualTrigger: true, missing: false, running: false,
    triggerPending: false, lastStatus: null, lastRunAt: null, nextRunAt: null, consecutiveFailures: 0, detail: null, error: null, description: null, ownerModule: "trade" }],
  disableJob: s.disable, enableJob: s.enable, triggerJob: s.trigger,
} }));
vi.mock("@/lib/use-ops-stream", () => ({ useOpsStream: () => {} }));
vi.mock("@/lib/i18n", () => ({ useT: () => (k: string) => k, useI18n: () => ({ locale: "zh", t: (k: string) => k }) }));
import { JobsTab } from "@/app/jobs/jobs-tab";
import { JOBS_COPY } from "@/app/jobs/copy";
const c = JOBS_COPY.zh;
let host: HTMLDivElement, root: Root, query: QueryClient;
beforeEach(() => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  vi.clearAllMocks(); s.enabled = true;
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  query = new QueryClient({ defaultOptions: { queries: { retry: false } } });
});
afterEach(async () => { await act(async () => root.unmount()); query.clear(); host.remove(); });
async function mount(canManage: boolean) {
  await act(async () => root.render(h(QueryClientProvider, { client: query }, h(JobsTab, { c, canManage }))));
  await act(async () => { await new Promise((r) => setTimeout(r, 30)); });
}
async function pickFromMore(item: string) {
  await act(async () => host.querySelector('[aria-haspopup="menu"]')!
    .dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", bubbles: true })));
  await act(async () => ([...document.querySelectorAll('[role="menuitem"]')].find((x) => x.textContent === item) as HTMLElement).click());
}
it("stops a job only after the consequence has been confirmed", async () => {
  await mount(true); await pickFromMore(c.jobsDisable);
  const dialog = document.querySelector('[role="dialog"]')!;
  expect(dialog.textContent).toContain(c.jobsDisableConfirm);
  expect(s.disable).not.toHaveBeenCalled();
  await act(async () => [...dialog.querySelectorAll("button")].find((b) => b.textContent === c.jobsDisable)!.click());
  expect(s.disable).toHaveBeenCalledWith("close-order");
});
it("enables a stopped job directly", async () => {
  s.enabled = false; await mount(true); await pickFromMore(c.jobsEnable);
  expect(s.enable).toHaveBeenCalledWith("close-order");
});
it("offers readers the run log but no write action", async () => {
  await mount(false);
  expect([...host.querySelectorAll("button")].some((b) => b.textContent === c.jobsLogs)).toBe(true);
  expect(host.querySelector('[aria-haspopup="menu"]')).toBeNull();
  expect([...host.querySelectorAll("button")].some((b) => b.textContent === c.jobsTrigger)).toBe(false);
});
