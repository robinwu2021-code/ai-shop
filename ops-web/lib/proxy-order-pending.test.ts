// @vitest-environment happy-dom
// 客服代客下单：换一个请求号就是第二单，结果没弄清之前只能用原号原内容再提交。
import { act, createElement as h } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
const s = vi.hoisted(() => ({ username: "OP1", create: vi.fn() }));
vi.mock("@/lib/auth", () => ({ useAuth: (f: (v: unknown) => unknown) => f({ username: s.username, tenantNo: "MAIN" }) }));
vi.mock("@/lib/api", () => ({ api: { createProxyOrder: s.create, listOpsMembers: async () => ({ records: [], total: 0 }) } }));
vi.mock("@/lib/i18n", () => ({ useI18n: () => ({ locale: "zh", t: (k: string) => k }), useT: () => (k: string) => k }));
vi.mock("@/lib/notify", () => ({ notify: { success: vi.fn(), error: vi.fn() } }));
import { ProxyCreateDrawer } from "@/app/orders/proxy-create-drawer";
import { ORDERS_COPY } from "@/app/orders/copy";
import { ApiError } from "@/lib/api/error";
const c = ORDERS_COPY.zh, PHONE = "+886912345678";
let host: HTMLDivElement, root: Root, client: QueryClient;
const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 30)); });
async function enter() {
  if (root) await act(async () => root.unmount());
  client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  root = createRoot(host);
  await act(async () => root.render(h(QueryClientProvider, { client }, h(ProxyCreateDrawer, { c, open: true, limitText: "", onClose: vi.fn() })))); await settle();
}
const button = (label: string) => [...document.querySelectorAll("button")].filter((b) => b.textContent === label).at(-1)!;
async function click(label: string) { await act(async () => button(label).click()); await settle(); }
async function type(id: string, value: string) {
  const el = document.querySelector<HTMLInputElement>(id)!;
  await act(async () => { Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(el, value); el.dispatchEvent(new Event("input", { bubbles: true })); }); await settle();
}
async function order() { await type("#px-phone", "5678"); await type("#px-fullphone", PHONE); await click(c.btnProxyCreate); }
beforeEach(() => {
  Object.assign(globalThis, { IS_REACT_ACT_ENVIRONMENT: true });
  localStorage.clear(); s.create.mockReset(); s.username = "OP1"; host = document.createElement("div"); document.body.append(host);
});
afterEach(async () => { await act(async () => root.unmount()); client.clear(); host.remove(); });

it("刷新后仍是同一个请求号；手机号不存，要重填", async () => {
  s.create.mockRejectedValueOnce(new Error("lost")).mockResolvedValue({ orderNo: "O1" });
  await enter(); await order();
  expect(JSON.stringify({ ...localStorage })).not.toContain("912345678");
  await enter();
  expect(button(c.btnProxyCreate)).toBeUndefined(); expect(button("pending.resend").disabled).toBe(true);
  await type("#px-resendphone", PHONE); await click("pending.resend");
  expect(s.create.mock.calls[1]![0]).toEqual(s.create.mock.calls[0]![0]); expect(localStorage).toHaveLength(0);
});
it("第一次就被明确拒绝：表单还在，再提交用新号", async () => {
  s.create.mockRejectedValueOnce(new ApiError(70047, "limit")).mockResolvedValue({ orderNo: "O1" });
  await enter(); await order(); await click(c.btnProxyCreate);
  expect(s.create.mock.calls[1]![0].idempotencyKey).not.toBe(s.create.mock.calls[0]![0].idempotencyKey);
});
it("重发被拒说明不了上一次：保留原号，人工核对后才能放弃", async () => {
  s.create.mockRejectedValueOnce(new Error("lost")).mockRejectedValue(new ApiError(70047, "limit"));
  await enter(); await order(); await click("pending.resend");
  expect(localStorage).toHaveLength(1); expect(document.body.textContent).toContain(c.proxyMustCheck);
  await click(c.proxyDiscard); expect(localStorage).toHaveLength(1);
  await click(c.proxyDiscard); expect(localStorage).toHaveLength(0); expect(button(c.btnProxyCreate)).toBeDefined();
});
it("别的操作员看不到；同一操作员的另一个标签页先发过，这边不再另发", async () => {
  s.create.mockRejectedValue(new Error("lost"));
  await enter(); await order();
  const saved = { ...localStorage }; s.username = "OP2"; await enter();
  expect(button(c.btnProxyCreate)).toBeDefined();
  s.username = "OP1"; localStorage.clear(); await enter();
  await type("#px-phone", "5678"); await type("#px-fullphone", PHONE);
  for (const [k, v] of Object.entries(saved)) localStorage.setItem(k, String(v));
  await click(c.btnProxyCreate);
  expect(s.create).toHaveBeenCalledTimes(1); expect(button("pending.resend")).toBeDefined();
});
