// @vitest-environment happy-dom
/** 收款流水页退款：结果没弄清之前只能用原来的号、金额、原因再问，退出重进、重启也一样 */
import { beforeEach, describe, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import { createI18n } from "vue-i18n";
import { createPinia } from "pinia";
import "./component-setup";
import zh from "../src/i18n/locale/zh-CN";

const m = vi.hoisted(() => ({
  show: undefined as undefined | (() => void), storeNo: "S1", disk: new Map<string, unknown>(), full: false,
  preview: vi.fn(), order: vi.fn(), single: vi.fn(), prompt: vi.fn(), confirm: vi.fn(),
}));
vi.mock("@/stores/merchant", () => ({ useMerchantStore: () => ({
  can: () => true, storeNo: m.storeNo, profile: { merchantNo: "M1" }, ensureProfile: async () => {}, ensureStores: async () => [], ensureStoreTimeZone: async () => {},
}) }));
vi.mock("@ai-shop/ui/prompt", () => ({ prompt: m.prompt, confirm: m.confirm }));
vi.mock("@/api", () => {
  const row = (no: string) => ({ kind: "PAYMENT", no, payOrderNo: no, amountMinor: 1000, payChannel: "X", payMethod: "ALIPAY", status: "SUCCEEDED", at: 1 });
  return { api: {
    mPayStatement: async () => ({ bizDate: "2026-12-25", currency: "CNY", paidCount: 2, paidMinor: 2000, refundCount: 0, refundMinor: 0,
      items: [row("PO1"), row("PO2")] }),
    mPayRefunds: async () => [], mPayRefund: m.single, mOrderRefundPreview: m.preview, mOrderRefund: m.order,
  } };
});
vi.mock("@dcloudio/uni-app", () => ({ onShow: (cb: () => void) => { m.show = cb; } }));
import { ApiError } from "@shared/net/http-client";
import Page from "../src/pages/pay-flow/index.vue";

const toast = vi.fn();
const timeout = () => new ApiError(-1, "request:fail timeout");
let page: VueWrapper;

/** 进页面；再调一次等于退出后重进（组件状态全丢，只剩设备上存的） */
async function enter() {
  page?.unmount();
  page = mount(Page, { global: { plugins: [createPinia(), createI18n({ legacy: false, locale: "zh-CN", messages: { "zh-CN": zh } })],
    stubs: { "app-overlay": true, "sh-scaffold": { template: "<div><slot /></div>" } } } });
  m.show?.();
  await flushPromises();
}
const links = (text: string) => page.findAll(".sh-link").filter((x) => x.text() === text);
/** 店员再点一次退这笔：有待确认的就是「确认结果」，否则还是「退款」 */
async function tap(row = 0) {
  await (links("确认结果")[0] ?? links("退款")[row])!.trigger("tap");
  await flushPromises();
}
const saved = () => [...m.disk.values()].map((v) => JSON.parse(String(v)));

const paths = {
  single: { call: m.single, no: "outRefundNo", ok: { status: "DISPATCHED" }, order: null },
  order: { call: m.order, no: "requestKey", order: "OS1",
    ok: { refundNo: "SRX1", storeOrderNo: "OS1", amountMinor: 500, currency: "CNY",
      legs: [{ route: "ORIGINAL", paymentMethod: "ALIPAY", amountMinor: 500, outcome: "PROCESSING", nextStep: "WAIT", failMessage: null }] } },
} as const;

beforeEach(() => {
  for (const f of [m.preview, m.order, m.single, m.prompt, m.confirm, toast]) f.mockReset();
  m.disk.clear();
  m.full = false;
  m.storeNo = "S1";
  vi.stubGlobal("uni", { ...(globalThis as { uni?: object }).uni, showToast: toast,
    getStorageSync: (k: string) => m.disk.get(k) ?? "",
    setStorageSync: (k: string, v: unknown) => { if (m.full) throw new Error("storage full"); m.disk.set(k, v); },
    removeStorageSync: (k: string) => { m.disk.delete(k); } });
  m.confirm.mockResolvedValue(true);
  m.prompt.mockImplementation(async (o: { maxlength?: number }) => (o.maxlength ? "客人退货" : "5"));
});

describe.each(["single", "order"] as const)("%s refund", (kind) => {
  const path = paths[kind];
  beforeEach(() => m.preview.mockResolvedValue({ storeOrderNo: path.order, currency: "CNY", refundableMinor: 1500, legs: [] }));

  it("asks again with the same number, amount and reason after a timeout", async () => {
    path.call.mockRejectedValueOnce(timeout()).mockResolvedValue(path.ok);
    await enter();
    await tap();
    expect(page.text()).toContain("退款结果待确认");
    expect(toast).toHaveBeenLastCalledWith(expect.objectContaining({ title: expect.stringContaining("不要另外退款") }));
    m.prompt.mockClear();
    await tap();
    expect(path.call).toHaveBeenCalledTimes(2);
    expect(path.call.mock.calls[1]).toEqual(path.call.mock.calls[0]);
    expect(m.prompt).not.toHaveBeenCalled();
    expect(m.disk.size).toBe(0);
    expect(page.text()).not.toContain("退款结果待确认");
  });

  it("keeps the number across leaving the page", async () => {
    path.call.mockRejectedValueOnce(timeout()).mockResolvedValue(path.ok);
    await enter();
    await tap();
    await enter();
    await tap();
    expect(path.call).toHaveBeenCalledTimes(2);
    expect(path.call.mock.calls[1]).toEqual(path.call.mock.calls[0]);
  });

  it("is on the device before it is sent, and stays there if the app dies mid-flight", async () => {
    path.call.mockImplementationOnce(() => { expect(saved()).toHaveLength(1); return new Promise(() => {}); }).mockResolvedValue(path.ok);
    await enter();
    await tap();
    await enter();
    await tap();
    expect(path.call.mock.calls[1]).toEqual(path.call.mock.calls[0]);
  });

  it("does not send what it could not save", async () => {
    m.full = true;
    await enter();
    await tap();
    expect(path.call).not.toHaveBeenCalled();
  });

  it.each([10410, 10500, 70045, 70084, 10409, 401])("keeps it when the answer %i does not prove nothing happened", async (code) => {
    path.call.mockRejectedValue(new ApiError(code, "x"));
    await enter();
    await tap();
    expect(m.disk.size).toBe(1);
    await tap();
    expect(path.call.mock.calls[1]).toEqual(path.call.mock.calls[0]);
  });

  it("keeps it when the answer cannot be read", async () => {
    path.call.mockResolvedValue(null);
    await enter();
    await tap();
    expect(m.disk.size).toBe(1);
  });

  it("starts over with a new number once the server has refused", async () => {
    path.call.mockRejectedValueOnce(new ApiError(70086, "可退金额不足")).mockResolvedValue(path.ok);
    await enter();
    await tap();
    expect(m.disk.size).toBe(0);
    expect(toast).toHaveBeenLastCalledWith(expect.objectContaining({ title: "可退金额不足" }));
    await tap();
    expect(path.call.mock.calls[1]![0][path.no]).not.toBe(path.call.mock.calls[0]![0][path.no]);
  });

  it("a permission refusal settles a first send, but not one whose earlier send may have gone through", async () => {
    path.call.mockRejectedValueOnce(new ApiError(70006, "没有权限"));
    await enter();
    await tap();
    expect(m.disk.size).toBe(0);

    path.call.mockRejectedValueOnce(timeout()).mockRejectedValueOnce(new ApiError(70006, "没有权限")).mockRejectedValueOnce(new ApiError(70086, "可退金额不足"));
    await tap();
    await tap();
    expect(m.disk.size).toBe(1);
    // 认过退款号之后才判的拒绝，说明这个号从来没退成过
    await tap();
    expect(m.disk.size).toBe(0);
  });

  it("belongs to one store", async () => {
    path.call.mockRejectedValue(timeout());
    await enter();
    await tap();
    m.storeNo = "S2";
    await enter();
    expect(links("确认结果")).toHaveLength(0);
    m.storeNo = "S1";
    await enter();
    expect(links("确认结果").length).toBeGreaterThan(0);
  });

  it("ignores a second tap while the first is still going", async () => {
    path.call.mockReturnValue(new Promise(() => {}));
    await enter();
    const link = links("退款")[0]!;
    await link.trigger("tap");
    await link.trigger("tap");
    await flushPromises();
    await tap();
    expect(path.call).toHaveBeenCalledTimes(1);
  });
});

it("keeps two payments' refunds apart and saves only what a retry needs", async () => {
  m.preview.mockResolvedValue({ storeOrderNo: null, currency: null, refundableMinor: 0, legs: [] });
  m.single.mockRejectedValueOnce(timeout()).mockRejectedValueOnce(timeout()).mockResolvedValue({ status: "DISPATCHED" });
  await enter();
  await tap();
  await links("退款")[0]!.trigger("tap");
  await flushPromises();
  expect(saved()).toEqual([{
    PO1: { payOrderNo: "PO1", storeOrderNo: null, amountMinor: 500, currency: "CNY", reason: "客人退货", key: expect.any(String) },
    PO2: { payOrderNo: "PO2", storeOrderNo: null, amountMinor: 500, currency: "CNY", reason: "客人退货", key: expect.any(String) },
  }]);
  await tap();
  expect(Object.keys(saved()[0])).toEqual(["PO2"]);
});

it("another payment of the same order resumes the pending refund instead of opening a second", async () => {
  m.preview.mockResolvedValue({ storeOrderNo: "OS1", currency: "CNY", refundableMinor: 1500, legs: [] });
  m.order.mockRejectedValueOnce(timeout()).mockResolvedValue(paths.order.ok);
  await enter();
  await tap();
  m.prompt.mockClear();
  await links("退款")[0]!.trigger("tap");
  await flushPromises();
  expect(m.prompt).not.toHaveBeenCalled();
  expect(m.order.mock.calls[1]).toEqual(m.order.mock.calls[0]);
});

it("a partly failed order refund is an answer: the rest is a new refund", async () => {
  m.preview.mockResolvedValue({ storeOrderNo: "OS1", currency: "CNY", refundableMinor: 1500, legs: [] });
  m.order.mockResolvedValue({ ...paths.order.ok, legs: [{ ...paths.order.ok.legs[0], outcome: "FAILED", nextStep: "NONE", failMessage: "渠道拒绝" }] });
  await enter();
  await tap();
  expect(m.disk.size).toBe(0);
  expect(m.confirm).toHaveBeenLastCalledWith(expect.objectContaining({ title: "退款没有全部成功" }));
});
