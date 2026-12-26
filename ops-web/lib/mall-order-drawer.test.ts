// @vitest-environment happy-dom
// 订单抽屉只看；发货、批准退款、核款、异常退款各在自己的弹窗里提交。
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { act, createElement as h } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
const s = vi.hoisted(() => ({ username: "OP1", order: vi.fn(), ship: vi.fn(), review: vi.fn(), approve: vi.fn(), instructions: vi.fn(), confirm: vi.fn(), action: vi.fn(), receipts: vi.fn(), refunds: vi.fn(), request: vi.fn() }));
vi.mock("@/lib/api", () => ({ api: {
  mallOrder: s.order, shipMallOrder: s.ship, reviewMallRefund: s.review, approveMallRefund: s.approve,
  offlineInstructions: s.instructions, offlineClaims: async () => [], confirmOfflinePayment: s.confirm, offlineAction: s.action,
  offlineReceiptDocumentation: async () => ({ confirmations: [], testAllowed: false }), offlineCollectors: async () => [{ collectorNo: "C1", displayName: "Collector" }],
  mallCashReceipts: s.receipts, mallCashRefunds: s.refunds, requestMallCashRefund: s.request,
} }));
vi.mock("@/lib/use-can", () => ({ useCan: () => () => true }));
vi.mock("@/lib/notify", () => ({ notify: { success: vi.fn(), error: vi.fn(), info: vi.fn() } }));
vi.mock("@/lib/auth", () => ({ useAuth: (f: (v: unknown) => unknown) => f({ username: s.username, tenantNo: "MAIN" }) }));
import { OrderDrawer } from "@/app/mall/order-drawer";
import { MALL_COPY } from "@/app/mall/copy";
const c = MALL_COPY.zh;
const twd = (minor: string) => ({ currency: "TWD", minor });
let host: HTMLDivElement, root: Root, query: QueryClient;
const closed = vi.fn();
const detail = (paymentStatus: string, extra = {}) => ({
  summary: { order: { orderNo: "O1", status: "OPEN", payable: twd("100") }, paymentStatus, fulfillmentStatus: "PENDING" },
  quote: { quoteNo: "Q1", components: [] }, paymentAttempts: [], shipments: [], refunds: [],
  hardwareItems: [{ orderComponentNo: "HC1", hardwareSkuNo: "POS", quantity: 2 }], ...extra,
});
const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 30)); });
const popup = () => document.querySelector<HTMLElement>('[data-surface="form-dialog"]');
const find = (text: string, scope: ParentNode = document) => [...scope.querySelectorAll("button")].find((b) => b.textContent === text)!;
async function click(text: string, scope?: ParentNode) { await act(async () => find(text, scope).click()); await settle(); }
async function type(selector: string, value: string) {
  const el = popup()!.querySelector(selector) as HTMLInputElement;
  await act(async () => { Object.getOwnPropertyDescriptor(Object.getPrototypeOf(el), "value")!.set!.call(el, value); el.dispatchEvent(new Event(el.tagName === "SELECT" ? "change" : "input", { bubbles: true })); });
}
async function mount(d: unknown) {
  s.order.mockResolvedValue(d);
  await act(async () => root.render(h(QueryClientProvider, { client: query }, h(OrderDrawer, { c, storeNo: "S1", orderNo: "O1", onClose: closed })))); await settle();
}
/** 等于刷新页面：组件与内存里的东西全没了，只剩浏览器里存下的 */
async function reload(d: unknown) { await act(async () => root.unmount()); query.clear(); root = createRoot(host); await mount(d); }
beforeEach(() => {
  s.username = "OP1";
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  vi.resetAllMocks(); localStorage.clear(); s.receipts.mockResolvedValue([]); s.refunds.mockResolvedValue([]);
  s.instructions.mockResolvedValue({ payable: twd("100"), profileNo: "P", profileVersion: 1, collectionMethod: "SALES_COLLECTION", platformMerchantNo: "PLAT", instructions: {} });
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  query = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
});
afterEach(async () => { await act(async () => root.unmount()); query.clear(); host.remove(); });

it("shows an order without any input until an action is opened", async () => {
  await mount(detail("PAID"));
  expect(document.querySelectorAll("[role=dialog] input, [role=dialog] textarea, [role=dialog] select")).toHaveLength(0);
  expect(popup()).toBeNull();
});
it("keeps one shipment operation number while its result is unknown, even if the dialog is reopened", async () => {
  await mount(detail("PAID")); s.ship.mockRejectedValue(new Error("lost"));
  await click(c.btnNewShipment); expect(find(c.btnShip, popup()!).disabled).toBe(true);
  await type("#sh-carrier", "SF"); await type("#sh-no", "T1"); await click(c.btnShip, popup()!);
  await click("取消", popup()!); expect(popup()).toBeNull();
  await click(c.btnNewShipment); await click(c.btnShip, popup()!);
  expect(s.ship).toHaveBeenCalledTimes(2); expect(s.ship.mock.calls[1]).toEqual(s.ship.mock.calls[0]);
  expect(s.ship.mock.calls[0]![2]).toMatchObject({ orderComponentNo: "HC1", carrierCode: "SF", trackingNo: "T1", quantity: 1 });
});
it("approves a refund only within the reviewed limit", async () => {
  await mount(detail("PAID", { refunds: [{ refundNo: "R1", requestDigest: "D", reviewStatus: "REQUESTED", status: "PENDING" }] }));
  s.review.mockResolvedValue({ reviewQuoteNo: "RQ", preview: { approvalDigest: "AD", cashLimit: { currency: "CNY", minor: "10000" }, creditLimit: { currency: "CNY", minor: "0" } } }); s.approve.mockResolvedValue({});
  await click(c.btnReview); expect(s.approve).not.toHaveBeenCalled();
  await type("#rf-ev", "checked"); await type("#rf-cash", "100.01"); expect(find(c.btnApprove, popup()!).disabled).toBe(true);
  await type("#rf-cash", "80"); await click(c.btnApprove, popup()!);
  expect(s.approve).toHaveBeenCalledWith("S1", "O1", "R1", expect.objectContaining({ approvalDigest: "AD", reviewQuoteNo: "RQ", cashAmount: { currency: "CNY", minor: "8000" }, reviewEvidence: "checked" }));
  expect(popup()).toBeNull();
});
it("keeps an unknown confirmation after a reload and looks it up instead of confirming again", async () => {
  await mount(detail("UNPAID")); s.confirm.mockRejectedValue(new Error("lost"));
  await click(c.btnDirectConfirm); await type("#cf-collector", "C1"); await type("#cf-at", "2026-12-01T10:00:00"); await type("#cf-ref", "REF"); await type("#cf-reason", "bank checked");
  await click(c.btnSubmitConfirm, popup()!); expect(s.confirm).toHaveBeenCalledTimes(1);
  const sent = s.confirm.mock.calls[0]![2];
  expect(popup()).toBeNull(); expect(find(c.btnDirectConfirm).disabled).toBe(true);
  await reload(detail("UNPAID")); expect(find(c.btnDirectConfirm).disabled).toBe(true); expect(find(c.reviewRetry)).toBeUndefined();
  expect(find("银行对账并解除原订单占用")?.disabled ?? true).toBe(true);
  s.action.mockResolvedValue(null); await click(c.reviewLookup); await click(c.reviewRetry);
  expect(s.confirm).toHaveBeenCalledTimes(2); expect(s.confirm.mock.calls[1]![2]).toEqual(sent);
  s.action.mockResolvedValue({ actionNo: s.confirm.mock.calls[0]![2].actionNo, status: "APPLIED", paymentNo: "PAY" });
  await click(c.reviewLookup); expect(s.confirm).toHaveBeenCalledTimes(2); expect(localStorage).toHaveLength(0);
  expect(find(c.btnDirectConfirm).disabled).toBe(false);
});
async function confirmOnce() {
  await click(c.btnDirectConfirm); await type("#cf-collector", "C1"); await type("#cf-at", "2026-12-01T10:00:00"); await type("#cf-ref", "REF"); await type("#cf-reason", "bank checked");
  await click(c.btnSubmitConfirm, popup()!);
}
it("a refused confirmation stays in the form and is corrected under a new number", async () => {
  await mount(detail("UNPAID")); s.action.mockResolvedValue(null);
  s.confirm.mockRejectedValueOnce(Object.assign(new Error("INVALID_REFERENCE"), { code: 10400 })).mockResolvedValue({ actionNo: "A2", status: "APPLIED" });
  await confirmOnce(); expect(popup()).not.toBeNull(); expect(localStorage).toHaveLength(0);
  await type("#cf-ref", "REF2"); await click(c.btnSubmitConfirm, popup()!);
  const [a, b] = s.confirm.mock.calls.map((x) => x[2]);
  expect(b.actionNo).not.toBe(a.actionNo); expect(popup()).toBeNull();
});
it("another operator does not see the pending confirmation", async () => {
  await mount(detail("UNPAID")); s.confirm.mockRejectedValue(new Error("lost")); await confirmOnce();
  s.username = "OP2"; await reload(detail("UNPAID"));
  expect(find(c.btnDirectConfirm).disabled).toBe(false); expect(find(c.reviewLookup)).toBeUndefined();
});
it("sends nothing when the browser cannot save the number", async () => {
  await mount(detail("UNPAID"));
  const full = vi.spyOn(window, "localStorage", "get").mockReturnValue({ getItem: () => null, removeItem: () => {}, setItem: () => { throw new Error("full"); } } as unknown as Storage);
  await confirmOnce(); full.mockRestore();
  expect(s.confirm).not.toHaveBeenCalled(); expect(popup()).not.toBeNull();
});
it("requests an exception refund from its own dialog and freezes it when the result is unknown", async () => {
  s.receipts.mockResolvedValue([{ paymentNo: "PAY1", amount: twd("100"), refundedMinor: "0", pendingRefund: false, exceptionCash: true }]); s.request.mockRejectedValue(new Error("lost"));
  await mount(detail("UNPAID")); await click("申请退还剩余异常款 · PAY1"); expect(s.request).not.toHaveBeenCalled(); expect(find("申请退还剩余异常款", popup()!).disabled).toBe(true);
  await type("input", "duplicate"); await click("申请退还剩余异常款", popup()!);
  expect(s.request).toHaveBeenCalledWith("S1", "O1", expect.objectContaining({ paymentNo: "PAY1", reason: "duplicate" }));
  expect(popup()).toBeNull(); expect(document.body.textContent).toContain("结果待核实"); expect(find("查询原记录")).toBeTruthy();
  // 存下的只有编号，没有理由；刷新后查不到，重填仍用原编号
  const first = s.request.mock.calls[0]![2];
  expect(JSON.stringify({ ...localStorage })).toContain(first.refundNo); expect(JSON.stringify({ ...localStorage })).not.toContain("duplicate");
  await reload(detail("UNPAID")); await click("查询原记录"); await click("重新填写，仍用原编号提交");
  await type("input", "again"); s.request.mockResolvedValue({ refundNo: first.refundNo, paymentNo: "PAY1", amount: twd("100"), status: "AWAITING_PAYOUT", reason: "again", rejection: null, actions: [] });
  await click("申请退还剩余异常款", popup()!);
  expect(s.request.mock.calls[1]![2]).toMatchObject({ refundNo: first.refundNo, reason: "again" }); expect(localStorage).toHaveLength(0);
});
