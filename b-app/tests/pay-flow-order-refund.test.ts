// @vitest-environment happy-dom
import { beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount } from "@vue/test-utils";
import { createI18n } from "vue-i18n";
import { createPinia } from "pinia";
import "./component-setup";
import zh from "../src/i18n/locale/zh-CN";

const hooks = vi.hoisted(() => ({ show: undefined as undefined | (() => void) }));
const calls = vi.hoisted(() => ({ preview: vi.fn(), order: vi.fn(), single: vi.fn(), prompt: vi.fn(), confirm: vi.fn() }));
vi.mock("@/stores/merchant", () => ({ useMerchantStore: () => ({ can: () => true, storeNo: "S1", profile: { merchantNo: "M1" },
  ensureProfile: async () => {}, ensureStores: async () => [], ensureStoreTimeZone: async () => {} }) }));
vi.mock("@ai-shop/ui/prompt", () => ({ prompt: calls.prompt, confirm: calls.confirm }));
vi.mock("@/api", () => ({ api: {
  mPayStatement: async () => ({ bizDate: "2026-12-16", currency: "CNY", paidCount: 1, paidMinor: 1000, refundCount: 0, refundMinor: 0,
    items: [{ kind: "PAYMENT", no: "PO1", payOrderNo: "PO1", amountMinor: 1000, payChannel: "X", payMethod: "ALIPAY", status: "SUCCEEDED", at: 1 }] }),
  mPayRefunds: async () => [], mPayRefund: calls.single, mOrderRefundPreview: calls.preview, mOrderRefund: calls.order,
} }));
vi.mock("@dcloudio/uni-app", () => ({ onShow: (cb: () => void) => { hooks.show = cb; } }));
import Page from "../src/pages/pay-flow/index.vue";

const toast = vi.fn();
async function tapRefund() {
  const page = mount(Page, { global: { plugins: [createPinia(), createI18n({ legacy: false, locale: "zh-CN", messages: { "zh-CN": zh } })],
    stubs: { "app-overlay": true, "sh-scaffold": { template: "<div><slot /></div>" } } } });
  hooks.show?.();
  await flushPromises();
  await page.findAll(".sh-link").find((x) => x.text() === "退款")!.trigger("tap");
  await flushPromises();
}
beforeEach(() => {
  Object.values(calls).forEach((c) => c.mockReset());
  toast.mockReset();
  vi.stubGlobal("uni", { ...(globalThis as { uni?: object }).uni, showToast: toast, removeStorageSync: vi.fn() });
  calls.confirm.mockResolvedValue(true);
});

it("refunds a store order's payment from the order and tells the cashier what is left to do", async () => {
  calls.preview.mockResolvedValueOnce({ storeOrderNo: "OS1", currency: "CNY", refundableMinor: 1500, legs: [] })
    .mockResolvedValueOnce({ storeOrderNo: "OS1", currency: "CNY", refundableMinor: 1500, legs: [
      { route: "TERMINAL", paymentMethod: "CARD", amountMinor: 1000 }, { route: "CASH", paymentMethod: "CASH", amountMinor: 200 }] });
  calls.prompt.mockResolvedValueOnce("12").mockResolvedValueOnce("客人退货");
  calls.order.mockResolvedValue({ refundNo: "SRX1", storeOrderNo: "OS1", amountMinor: 1200, currency: "CNY", legs: [
    { route: "TERMINAL", paymentMethod: "CARD", amountMinor: 1000, outcome: "FAILED", nextStep: "NONE", failMessage: "渠道拒绝" },
    { route: "CASH", paymentMethod: "CASH", amountMinor: 200, outcome: "CASH_TO_RETURN", nextStep: "RETURN_CASH", failMessage: null }] });
  await tapRefund();
  expect(calls.preview.mock.calls).toEqual([[{ payOrderNo: "PO1" }], [{ storeOrderNo: "OS1", amountMinor: 1200 }]]);
  expect(calls.prompt.mock.calls[0][0].hint).toContain("15");
  expect(calls.confirm.mock.calls[0][0].hint).toMatch(/到刷卡机退.*10.*退现金.*2/);
  expect(calls.order).toHaveBeenCalledWith({ storeOrderNo: "OS1", amountMinor: 1200, reason: "客人退货", requestKey: expect.any(String) });
  expect(calls.confirm.mock.calls[1][0]).toMatchObject({ title: "退款没有全部成功", alert: true });
  expect(calls.confirm.mock.calls[1][0].hint).toMatch(/渠道拒绝[\s\S]*请把现金退给顾客/);
  expect(calls.single).not.toHaveBeenCalled();
});

it("does not ask for an amount when the order has nothing left to refund", async () => {
  calls.preview.mockResolvedValue({ storeOrderNo: "OS1", currency: "CNY", refundableMinor: 0, legs: [] });
  await tapRefund();
  expect(toast).toHaveBeenCalledWith(expect.objectContaining({ title: "这张订单没有可退的金额" }));
  expect(calls.prompt).not.toHaveBeenCalled();
});

it("keeps refunding the payment itself when it belongs to no store order", async () => {
  calls.preview.mockResolvedValue({ storeOrderNo: null, currency: null, refundableMinor: 0, legs: [] });
  calls.prompt.mockResolvedValueOnce("10").mockResolvedValueOnce("客人退货");
  calls.single.mockResolvedValue({ status: "DISPATCHED" });
  await tapRefund();
  expect(calls.single).toHaveBeenCalledWith(expect.objectContaining({ payOrderNo: "PO1", amountMinor: 1000 }));
  expect(calls.order).not.toHaveBeenCalled();
});
