// @vitest-environment happy-dom
// 支付订单「人工确认到账」与迟到款退款：提交中关不掉；结果未明时锁住，查过原记录才放开。
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, createElement as h, type ReactElement } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { PayOpsError } from "@/app/payment-center/_api/client";

const { shop } = vi.hoisted(() => ({ shop: { orderPaymentResolutions: vi.fn(), refundOrderPaymentResolution: vi.fn() } }));
vi.mock("@/lib/api", () => ({ api: shop }));
vi.mock("@/lib/use-can", () => ({ useCan: () => () => true }));

const { OrderPaymentResolutions } = await import("@/app/payment-center/order-payment-resolutions");
const { outcomeUnknown } = await import("@/app/payment-center/shared");
const { ActionForm } = await import("@/components/ui/action-form");
const { useActionHost } = await import("@/components/ui/action-host");

let root: Root;
let host: HTMLDivElement;
beforeEach(() => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  shop.orderPaymentResolutions.mockReset(); shop.refundOrderPaymentResolution.mockReset();
});
afterEach(async () => { await act(async () => root.unmount()); host.remove(); document.body.innerHTML = ""; });

const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 10)); });
const render = async (el: ReactElement) => {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  await act(async () => root.render(h(QueryClientProvider, { client }, el)));
  await settle();
};
const surface = (name: string) => document.querySelector(`[data-surface="${name}"]`);
const button = (text: string, within: Element | null = document.body) =>
  [...(within?.querySelectorAll("button") ?? [])].find((b) => b.textContent?.trim() === text);
const click = async (el: HTMLElement | undefined) => { expect(el).toBeDefined(); await act(async () => el!.click()); await settle(); };
const escape = () => act(async () => { document.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape", bubbles: true })); });

describe("outcomeUnknown", () => {
  it("超时、断网、5xx 是未明；业务拒绝不是；包过一层也认得", () => {
    const e = (status: number) => new PayOpsError("x", { status });
    expect([e(0), e(502), new TypeError("fetch failed")].map(outcomeUnknown)).toEqual([true, true, true]);
    expect(outcomeUnknown(e(409))).toBe(false);
    expect(outcomeUnknown(new Error("x", { cause: e(409) }))).toBe(false);
    expect(outcomeUnknown(new Error("x", { cause: e(0) }))).toBe(true);
  });
});

describe.each(["drawer", "form"] as const)("ActionForm 资金锁（%s）", (kind) => {
  const shell = kind === "drawer" ? "drawer" : "form-dialog";
  const submit = vi.fn();
  const lookup = vi.fn();
  function Page() {
    const api = useActionHost<{ id: string }>({ allow: () => true, getRowId: (r) => r.id, actions: [{
      key: "settle", label: "到账", kind, render: (ctx) => h(ActionForm, {
        fields: [{ key: "amount", label: "金额" }], initial: { amount: "10" }, draft: null, notify: false,
        onSubmit: submit, onDone: ctx.close, recovery: { unknown: outcomeUnknown, lookup },
      }),
    }] });
    return h("div", null, h("button", { type: "button", onClick: () => api.open("settle", { id: "1" }) }, "打开"), api.node);
  }
  beforeEach(async () => { submit.mockReset(); lookup.mockReset(); await render(h(Page)); await click(button("打开")); });

  it("提交中关不掉", async () => {
    let done!: () => void;
    submit.mockReturnValue(new Promise<void>((r) => { done = r; }));
    await click(button("保存"));
    await escape();
    expect(surface(shell)).not.toBeNull();
    expect(button("取消")?.disabled).toBe(true);
    await act(async () => done()); await settle();
    expect(surface(shell)).toBeNull();
  });

  it("结果未明：锁住字段与按钮，没查到才能用原内容重试", async () => {
    submit.mockRejectedValueOnce(new PayOpsError("超时", { status: 0 })).mockResolvedValueOnce(undefined);
    lookup.mockResolvedValue(false);
    await click(button("保存"));
    await escape();
    expect(surface(shell)).not.toBeNull();
    expect(button("保存")?.disabled).toBe(true);
    expect(surface(shell)!.querySelector("fieldset")!.disabled).toBe(true);
    expect(button("原样重试")).toBeUndefined();
    await click(button("查询原记录"));
    await click(button("原样重试"));
    expect(submit.mock.calls[1]).toEqual(submit.mock.calls[0]);
    expect(surface(shell)).toBeNull();
  });

  it("查到已生效就收尾，不再提交", async () => {
    submit.mockRejectedValueOnce(new PayOpsError("坏网关", { status: 502 }));
    lookup.mockResolvedValue(true);
    await click(button("保存"));
    await click(button("查询原记录"));
    expect(submit).toHaveBeenCalledTimes(1);
    expect(surface(shell)).toBeNull();
  });

  it("明确被拒绝时不锁", async () => {
    submit.mockRejectedValueOnce(new PayOpsError("金额不一致", { status: 409 }));
    await click(button("保存"));
    expect(button("保存")?.disabled).toBe(false);
    expect(button("查询原记录")).toBeUndefined();
    await click(button("取消"));
    expect(surface(shell)).toBeNull();
  });
});

describe("迟到款退款", () => {
  const row = { payNo: "O1", paymentNo: "P1", reason: "LATE_PAYMENT", status: "MANUAL_REQUIRED", amountMinor: 1000, currency: "TWD", refundNo: null as string | null, refundErrorCode: null, canRefund: true };
  const dialog = () => surface("form-dialog");
  const open = async () => { shop.orderPaymentResolutions.mockResolvedValue([row]); await render(h(OrderPaymentResolutions)); await click(button("按原单退款")); };

  it("报错后锁住；查到退款已建就收尾，不会退第二次", async () => {
    await open();
    shop.refundOrderPaymentResolution.mockRejectedValue(new Error("网络异常"));
    await click(button("按原单退款", dialog()));
    await escape();
    expect(dialog()).not.toBeNull();
    expect(button("按原单退款", dialog())?.disabled).toBe(true);
    shop.orderPaymentResolutions.mockResolvedValue([{ ...row, status: "REFUNDING", refundNo: "PR1" }]);
    await click(button("查询原退款记录"));
    expect(dialog()).toBeNull();
    expect(shop.refundOrderPaymentResolution).toHaveBeenCalledTimes(1);
  });

  it("查到没建过退款：放开，可原样重试", async () => {
    await open();
    shop.refundOrderPaymentResolution.mockRejectedValueOnce(new Error("网络异常")).mockResolvedValueOnce({ ...row, status: "RESOLVED", refundNo: "PR1" });
    await click(button("按原单退款", dialog()));
    await click(button("查询原退款记录"));
    await click(button("原样重试", dialog()));
    expect(shop.refundOrderPaymentResolution.mock.calls).toEqual([["O1", "P1"], ["O1", "P1"]]);
    expect(dialog()).toBeNull();
  });

  it("查询本身失败或查不到这笔：继续锁住", async () => {
    await open();
    shop.refundOrderPaymentResolution.mockRejectedValue(new Error("网络异常"));
    await click(button("按原单退款", dialog()));
    shop.orderPaymentResolutions.mockResolvedValue([]);
    await click(button("查询原退款记录"));
    expect(button("按原单退款", dialog())?.disabled).toBe(true);
    await escape();
    expect(dialog()).not.toBeNull();
  });
});
