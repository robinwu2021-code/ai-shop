// @vitest-environment happy-dom
// 运营端任务清单 C 组：查询失败要说出来，不能画成「没有」；灰掉的菜单项要看得到原因。
import { act, createElement as h, type ReactNode } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, describe, expect, it, vi, type Mock } from "vitest";

const s = vi.hoisted(() => ({ fns: {} as Record<string, Mock>, query: "" }));
vi.mock("@/lib/api", () => ({
  IS_MOCK: false,
  api: new Proxy({}, { get: (_t, k: string) => (s.fns[k] ??= vi.fn(async () => [])) }),
}));
vi.mock("next/navigation", () => ({
  useSearchParams: () => new URLSearchParams(s.query), usePathname: () => "/x", useRouter: () => ({ replace: vi.fn(), push: vi.fn() }),
}));
vi.mock("@/lib/i18n", () => ({ useI18n: () => ({ locale: "zh", t: (k: string) => k }), useT: () => (k: string) => k }));
vi.mock("@/lib/use-can", () => ({ useCan: () => () => true }));
vi.mock("@/lib/notify", () => ({ notify: { success: vi.fn(), error: vi.fn(), info: vi.fn(), retractError: vi.fn() } }));

import EInvoiceRangesPage from "@/app/e-invoices/ranges/page";
import { E_INVOICE_COPY } from "@/app/e-invoices/copy";
import { INVENTORY_COPY } from "@/app/inventory/copy";
import { LedgerTab } from "@/app/inventory/ledger-tab";
import { MEMBERS_COPY } from "@/app/members/copy";
import { PersonsTab } from "@/app/members/persons-tab";
import { StaffBlock } from "@/app/merchants/staff-block";
import { PayOpsError } from "@/app/payment-center/_api/client";
import type { PayCenterApi } from "@/app/payment-center/_api/api";
import type { MerchantRow } from "@/app/payment-center/_api/types";
import { EntityMoreForm, EntityPanel } from "@/app/payment-center/merchant-workspace";
import { MERCHANT_WS_COPY } from "@/app/payment-center/merchant-workspace-copy";
import { PAY_CENTER_COPY } from "@/app/payment-center/copy";
import { StoreMethods } from "@/app/payment-center/store-extras";
import { RowActions } from "@/components/ui/dropdown-menu";
import { ApiError } from "@/lib/api/error";

let host: HTMLDivElement, root: Root, client: QueryClient;
beforeEach(() => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  s.fns = {}; s.query = "";
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  client = new QueryClient({ defaultOptions: { queries: { retry: false, retryDelay: 0 }, mutations: { retry: false } } });
});
afterEach(async () => { await act(async () => root.unmount()); client.clear(); host.remove(); });

const tick = (ms: number) => act(async () => { await new Promise((r) => setTimeout(r, ms)); });
/** 先等一拍，再等到查询与提交都落定：只等固定毫秒数，机器一忙就偶发失败。封顶 1 秒，留给故意不落定的用例。 */
const settle = async (ms = 20) => {
  await tick(ms);
  for (let i = 0; i < 50 && client.isFetching() + client.isMutating() > 0; i++) await tick(20);
  await tick(0);
};
async function render(node: ReactNode) {
  await act(async () => root.render(h(QueryClientProvider, { client }, node)));
  await settle();
}
const btn = (label: string) => [...document.querySelectorAll("button")].find((b) => b.textContent === label);
const click = async (label: string) => { await act(async () => btn(label)!.click()); await settle(); };
async function set(el: Element, value: string) {
  await act(async () => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(el, value);
    el.dispatchEvent(new Event("input", { bubbles: true }));
  });
}
const down = () => vi.fn(async () => { throw new PayOpsError("网关超时", { status: 502 }); });

it("C2 支付方式加载失败：显示原因并能重试，不再一直转骨架", async () => {
  const methods = down();
  await render(h(StoreMethods, { api: { source: "t", stores: { methods }, products: { paymentMethods: vi.fn(async () => []) } } as unknown as PayCenterApi, storeNo: "S1", hasMerchant: true, run: (async (f: () => unknown) => f()) as never }));
  expect(host.textContent).toContain("网关超时");
  await click("table.retry");
  expect(methods).toHaveBeenCalledTimes(2);
});

describe("C3 商户资料", () => {
  const m = MERCHANT_WS_COPY.zh;
  const row = { merchantNo: "M1" } as MerchantRow;
  const rev = { revisionNo: "R1", revision: 1, purpose: "P", reviewStatus: "SUBMITTED" };
  const make = (detail: Mock, entityMaterials: Mock) => ({ source: "t", merchants: { detail, entityMaterials } }) as unknown as PayCenterApi;
  const ok = () => vi.fn(async () => ({ record: { profiles: [rev] } }));
  const missing = () => vi.fn(async () => { throw new PayOpsError("Entity snapshot not found", { status: 404 }); });
  const panels = {
    核对: (api: PayCenterApi) => h(EntityPanel, { api, row }),
    退回补件: (api: PayCenterApi) => h(EntityMoreForm, { api, row, run: (async (f: () => unknown) => f()) as never, onDone: vi.fn() }),
  };
  for (const [name, panel] of Object.entries(panels)) {
    it(`${name}：版本或资料取不到都报错，只有 404 才说没有`, async () => {
      await render(panel(make(down(), vi.fn())));
      expect(host.textContent).toContain("网关超时");
      expect(host.textContent).not.toContain(PAY_CENTER_COPY.zh.emptyProfiles);
      client.clear();
      await render(h("div", { key: "b" }, panel(make(ok(), down()))));
      expect(host.textContent).toContain("网关超时");
      expect(host.textContent).not.toContain(m.noEntity);
      client.clear();
      await render(h("div", { key: "c" }, panel(make(ok(), missing()))));
      expect(host.textContent).toContain(m.noEntity);
    });
  }
});

it("C3 订单库存链路：失败显示原因，不再拿页面说明顶替", async () => {
  const c = INVENTORY_COPY.zh;
  s.fns.getInvOrderTrace = vi.fn(async () => { throw new Error("库存服务没回应"); });
  await render(h(LedgerTab, { c }));
  await set(host.querySelector(`input[placeholder="${c.invTraceOrderPh}"]`)!, "SO1");
  await click(c.invTraceTitle);
  expect(host.textContent).toContain("库存服务没回应");
  expect(btn("table.retry")).toBeDefined();
});

describe("C4 发票号段", () => {
  const c = E_INVOICE_COPY.zh;
  const seller = { entityNo: "E1", sellerName: "店", currentPeriod: "11512", capabilities: ["ALLOCATE_RANGE"], rangeLowWater: 1 };
  it("当期号段取不到：不说「没有」，也不许领号", async () => {
    s.query = "entityNo=E1";
    s.fns.eInvoiceSellers = vi.fn(async () => ({ records: [seller], total: 1 }));
    let broken = true;
    s.fns.eInvoiceRanges = vi.fn(async (_e: string, q: { storeNo?: string; periodCode?: string }) => {
      if (q.periodCode && broken) throw new Error("读不到当期");
      return [];
    });
    await render(h(EInvoiceRangesPage));
    expect(host.textContent).toContain("读不到当期");
    expect(host.textContent).not.toContain(c.storeSummaryEmpty);
    expect(btn(c.fetchForStore)!.disabled).toBe(true);
    broken = false;
    await click("table.retry");
    expect(host.textContent).toContain(c.storeSummaryEmpty);
    expect(btn(c.fetchForStore)!.disabled).toBe(false);
  });
  it("营业人取不到要报错", async () => {
    s.query = "entityNo=E1";
    s.fns.eInvoiceSellers = vi.fn(async () => { throw new Error("读不到营业人"); });
    await render(h(EInvoiceRangesPage));
    expect(host.textContent).toContain("读不到营业人");
  });
});

describe("C5 人员", () => {
  const c = MEMBERS_COPY.zh;
  it("查无此人写明编号；别的失败能重试", async () => {
    s.fns.getOpsPerson = vi.fn(async () => { throw new ApiError(10404, "不存在"); });
    await render(h(PersonsTab, { c, canReveal: true, initialPersonNo: "PS-9" }));
    expect(host.textContent).toContain("没有编号为 PS-9 的人档");
    expect(s.fns.getOpsPerson).toHaveBeenCalledTimes(1);
    s.fns.getOpsPerson = vi.fn(async () => { throw new ApiError(500, "服务异常"); });
    await set(host.querySelector("input")!, "PS-8");
    await settle(350);
    await settle();
    expect(host.textContent).toContain("服务异常");
    expect(btn("table.retry")).toBeDefined();
  });
  it("打字时不逐字查，停下来只查一次", async () => {
    s.fns.getOpsPerson = vi.fn(async () => ({ personNo: "PS-1", phoneTail: "1234", userNo: null, memberships: [], merges: [] }));
    await render(h(PersonsTab, { c, canReveal: true, initialPersonNo: "" }));
    for (const v of ["P", "PS", "PS-", "PS-1"]) await set(host.querySelector("input")!, v);
    await settle(350);
    await settle();
    expect(s.fns.getOpsPerson.mock.calls).toEqual([["PS-1"]]);
    expect(host.textContent).toContain("1234");
  });
  it("商家「人员与授权」取不到要报错，不画成没有人员", async () => {
    s.fns.merchantStaff = vi.fn(async () => { throw new Error("人员取不到"); });
    await render(h(StaffBlock, { merchantNo: "M1" }));
    expect(host.textContent).toContain("人员取不到");
  });
});

it("C6 灰掉的菜单项把原因写在标签下面，点了没反应；没灰的不写", async () => {
  const onSelect = vi.fn();
  await render(h(RowActions, { actions: [
    { label: "归档", onSelect, disabled: true, hint: "还有自提点" },
    { label: "编辑", onSelect: vi.fn(), hint: "改名称" },
  ] }));
  await act(async () => host.querySelector("button")!.dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", bubbles: true })));
  const items = [...document.querySelectorAll<HTMLElement>('[role="menuitem"]')];
  expect(items.map((x) => x.textContent)).toEqual(["归档还有自提点", "编辑"]);
  await act(async () => items[0].click());
  expect(onSelect).not.toHaveBeenCalled();
});
