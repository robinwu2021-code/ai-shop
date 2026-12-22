// @vitest-environment happy-dom
// 订单抽屉只看；发货、批准退款、核款、异常退款各在自己的弹窗里提交。
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { act, createElement as h } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
const s = vi.hoisted(() => ({ order: vi.fn(), ship: vi.fn(), review: vi.fn(), approve: vi.fn(), instructions: vi.fn(), confirm: vi.fn(), action: vi.fn(), receipts: vi.fn(), refunds: vi.fn(), request: vi.fn() }));
vi.mock("@/lib/api", () => ({ api: {
  mallOrder: s.order, shipMallOrder: s.ship, reviewMallRefund: s.review, approveMallRefund: s.approve,
  offlineInstructions: s.instructions, offlineClaims: async () => [], confirmOfflinePayment: s.confirm, offlineAction: s.action,
  offlineReceiptDocumentation: async () => ({ confirmations: [], testAllowed: false }), offlineCollectors: async () => [{ collectorNo: "C1", displayName: "Collector" }],
  mallCashReceipts: s.receipts, mallCashRefunds: s.refunds, requestMallCashRefund: s.request,
} }));
vi.mock("@/lib/use-can", () => ({ useCan: () => () => true }));
vi.mock("@/lib/notify", () => ({ notify: { success: vi.fn(), error: vi.fn(), info: vi.fn() } }));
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
beforeEach(() => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  vi.resetAllMocks(); s.receipts.mockResolvedValue([]); s.refunds.mockResolvedValue([]);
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
it("locks the confirmation dialog and the drawer until an unknown result is resolved", async () => {
  await mount(detail("UNPAID")); s.confirm.mockRejectedValue(new Error("lost"));
  await click(c.btnDirectConfirm); await type("#cf-collector", "C1"); await type("#cf-at", "2026-12-01T10:00:00"); await type("#cf-ref", "REF"); await type("#cf-reason", "bank checked");
  await click(c.btnSubmitConfirm, popup()!); expect(s.confirm).toHaveBeenCalledTimes(1);
  expect(find("取消", popup()!).disabled).toBe(true); expect(find(c.btnSubmitConfirm, popup()!).disabled).toBe(true);
  await act(async () => { document.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape", bubbles: true })); }); await settle();
  expect(popup()).not.toBeNull(); expect(closed).not.toHaveBeenCalled();
  s.action.mockResolvedValue({ actionNo: s.confirm.mock.calls[0]![2].actionNo, status: "APPLIED", paymentNo: "PAY" });
  await click(c.reviewLookup, popup()!); expect(popup()).toBeNull(); expect(s.confirm).toHaveBeenCalledTimes(1);
});
it("requests an exception refund from its own dialog and freezes it when the result is unknown", async () => {
  s.receipts.mockResolvedValue([{ paymentNo: "PAY1", amount: twd("100"), refundedMinor: "0", pendingRefund: false, exceptionCash: true }]); s.request.mockRejectedValue(new Error("lost"));
  await mount(detail("UNPAID")); await click("申请退还剩余异常款 · PAY1"); expect(s.request).not.toHaveBeenCalled(); expect(find("申请退还剩余异常款", popup()!).disabled).toBe(true);
  await type("input", "duplicate"); await click("申请退还剩余异常款", popup()!);
  expect(s.request).toHaveBeenCalledWith("S1", "O1", expect.objectContaining({ paymentNo: "PAY1", reason: "duplicate" }));
  expect(popup()).toBeNull(); expect(document.body.textContent).toContain("结果待核实"); expect(find("查询原记录")).toBeTruthy();
});
