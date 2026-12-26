// @vitest-environment happy-dom
// 套餐核款：结果没弄清之前沿用原动作号与原内容，刷新、离开再进来都一样。
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { act, createElement as h } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";

const s = vi.hoisted(() => ({ confirm: vi.fn(), read: vi.fn(), lock: vi.fn() }));
vi.mock("@/lib/use-can", () => ({ useCan: () => () => true }));
vi.mock("@/lib/use-copy", () => ({ useCopy: (copy: { zh: unknown }) => copy.zh }));
vi.mock("@/components/offline/cash-refunds", () => ({ CashRefundsSection: () => null }));
vi.mock("@/app/mall/order-drawer", () => ({ ReceiptDocumentationSection: () => null }));
vi.mock("@/lib/api", () => ({ api: {
  confirmEntityPlanPurchase: s.confirm, entityPlanPurchase: s.read,
  reserveEntityPlanEvidence: async () => ({ assetKey: "EV1" }), uploadEntityPlanEvidence: async () => ({}),
} }));
import { ApiError } from "@/lib/api/error";
import { useAuth } from "@/lib/auth";
import { FinancialLockContext } from "@/lib/financial-lock";
import { EntityPlanPurchaseDetail } from "@/app/merchants/plan-purchases";
import { PLAN_PURCHASES_COPY } from "@/app/merchants/plan-purchases-copy";

const c = PLAN_PURCHASES_COPY.zh;
const order = (orderNo = "O1") => ({ orderNo, entityNo: "M1", storeNo: "S1", status: "SUBMITTED", purchaseSource: "MERCHANT", actions: [],
  offer: { name: "年付", price: { currency: "TWD", minor: 9900 } },
  claims: [{ claimNo: "CL1", status: "SUBMITTED", declaration: { amount: { currency: "TWD", minor: 9900 }, evidenceKey: "E0" }, reviewNote: "" }] });
let host: HTMLDivElement, root: Root | null = null, client: QueryClient;
const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 15)); });
/** 进这一单；再调一次等于刷新后重进 */
async function enter(orderNo?: string) {
  if (root) await act(async () => root!.unmount());
  root = createRoot(host);
  await act(async () => root!.render(h(QueryClientProvider, { client }, h(FinancialLockContext.Provider, { value: s.lock },
    h(EntityPlanPurchaseDetail, { order: order(orderNo) as never, onChanged: async () => {} })))));
  await settle();
}
const button = (text: string, scope: ParentNode = host) => [...scope.querySelectorAll("button")].filter((b) => b.textContent === text).at(-1);
const click = async (el?: HTMLElement) => { await act(async () => el!.click()); await settle(); };
const savedKeys = () => Object.keys(localStorage).filter((k) => k.startsWith("plan-confirm:"));
const popup = () => document.querySelector<HTMLElement>('[role="dialog"]')!;
async function fillAndSubmit() {
  await click(button(c.confirm));
  const input = (label: string) => popup().querySelector<HTMLInputElement>(`[aria-label="${label}"]`)!;
  for (const [label, value] of [[c.price, "99"], [c.paidAt, "2026-12-01T10:00:00"], [c.reference, "BANK-1"], [c.reason, "已核对"]]) {
    await act(async () => {
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(input(label), value);
      input(label).dispatchEvent(new Event("input", { bubbles: true }));
    });
  }
  Object.defineProperty(input(c.proof), "files", { value: [new File(["x"], "a.png", { type: "image/png" })] });
  await act(async () => { input(c.proof).dispatchEvent(new Event("change", { bubbles: true })); }); await settle();
  await click(button(c.confirm, popup()));
}

beforeEach(() => {
  Object.assign(globalThis, { IS_REACT_ACT_ENVIRONMENT: true });
  localStorage.clear();
  for (const f of Object.values(s)) f.mockReset();
  s.read.mockResolvedValue(order());
  useAuth.setState({ username: "op1", tenantNo: "MAIN" });
  host = document.createElement("div"); document.body.append(host);
  client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
});
afterEach(async () => { vi.restoreAllMocks(); await act(async () => root?.unmount()); root = null; host.remove(); });

it("超时后离开再进来：先查原动作，查不到再用原号原内容重试", async () => {
  s.confirm.mockRejectedValueOnce(new Error("timeout")).mockResolvedValue({ status: "APPLIED" });
  await enter();
  await fillAndSubmit();
  await enter();
  expect(button(c.confirm)).toBeUndefined();
  await click(button(c.lookup));
  await click(button(c.retry));
  expect(s.confirm.mock.calls[1]).toEqual(s.confirm.mock.calls[0]);
  expect(button(c.lookup)).toBeUndefined();
  await enter();
  expect(button(c.confirm)).toBeDefined();
});

it("查到原动作已有结果就清掉，不再发", async () => {
  s.confirm.mockRejectedValue(new Error("timeout"));
  await enter();
  await fillAndSubmit();
  await enter();
  s.read.mockResolvedValue({ ...order(), actions: [{ actionNo: s.confirm.mock.calls[0][2].actionNo, status: "APPLIED" }] });
  await click(button(c.lookup));
  expect(s.confirm).toHaveBeenCalledTimes(1);
  await enter();
  expect(button(c.lookup)).toBeUndefined();
});

it.each([10400, 10403, 70006])("明确被拒（%i）且查无此动作：清掉，改后用新号", async (code) => {
  s.confirm.mockRejectedValue(new ApiError(code, "被拒"));
  await enter();
  await fillAndSubmit();
  await enter();
  await fillAndSubmit();
  expect(s.confirm.mock.calls[1][2].actionNo).not.toBe(s.confirm.mock.calls[0][2].actionNo);
});

it("先存下再发；存不下就不发，并说明", async () => {
  s.confirm.mockImplementation(async () => { expect(savedKeys()).toHaveLength(1); return { status: "APPLIED" }; });
  await enter();
  await fillAndSubmit();
  expect(s.confirm).toHaveBeenCalledTimes(1);
  s.confirm.mockClear();
  vi.spyOn(window, "localStorage", "get").mockReturnValue({ getItem: () => null, setItem: () => { throw new Error("quota"); } } as never);
  await enter();
  await fillAndSubmit();
  expect(s.confirm).not.toHaveBeenCalled();
  expect(popup().textContent).toContain(c.notSaved);
});

it("按操作员和订单分开；别的标签页已经发过就不另发", async () => {
  s.confirm.mockRejectedValue(new Error("timeout"));
  await enter();
  await fillAndSubmit();
  const [key] = savedKeys(), saved = localStorage.getItem(key)!;
  await enter("O2");
  expect(button(c.lookup)).toBeUndefined();
  useAuth.setState({ username: "op2" });
  await enter();
  expect(button(c.lookup)).toBeUndefined();
  useAuth.setState({ username: "op1" });
  localStorage.removeItem(key);
  await enter();
  localStorage.setItem(key, saved);
  await fillAndSubmit();
  expect(s.confirm).toHaveBeenCalledTimes(1);
  expect(button(c.lookup)).toBeDefined();
});

it("只在请求进行中锁住，号已存下就能离开", async () => {
  s.confirm.mockRejectedValue(new Error("timeout"));
  await enter();
  await fillAndSubmit();
  expect(s.lock).toHaveBeenCalledWith("confirm:M1:O1", true);
  expect(s.lock.mock.calls.at(-1)).toEqual(["confirm:M1:O1", false]);
});
