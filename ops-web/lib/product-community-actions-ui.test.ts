// @vitest-environment happy-dom
// 商品、履约、社区三处的审批与停用：打开弹窗不提交，确认才提交，参数与拆分前一致。
import { act, createElement as h, type ReactNode } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, expect, it, vi } from "vitest";

const s = vi.hoisted(() => ({
  rows: {} as Record<string, unknown>,
  calls: [] as unknown[][],
  query: "",
}));
/** 读接口按名字给数据，写接口只记账 */
vi.mock("@/lib/api", () => ({
  api: new Proxy({}, {
    get: (_t, name: string) => async (...args: unknown[]) => {
      if (/^(list|suggest|duplicate|goodsDraft|nearby)/.test(name)) return name in s.rows ? s.rows[name] : { records: [], total: 0 };
      s.calls.push([name, ...args]);
      return { status: "ON_SALE" };
    },
  }),
}));
vi.mock("next/navigation", () => ({ useSearchParams: () => new URLSearchParams(s.query) }));
vi.mock("@/lib/i18n", () => ({ useI18n: () => ({ locale: "zh", t: (k: string) => k }), useT: () => (k: string) => k }));
vi.mock("@/lib/notify", () => ({ notify: { success: vi.fn(), error: vi.fn() } }));
// 地图与区划联想是外部能力，这里只看提交
vi.mock("@/app/communities/apply-map", () => ({ ApplyMap: () => null }));
vi.mock("@/app/communities/region-suggest", () => ({
  RegionSuggest: ({ onPick }: { onPick: (code: string) => void }) => h("button", { onClick: () => onPick("440309001") }, "suggest"),
}));
vi.mock("@/app/communities/region-chooser", () => ({ RegionChooser: ({ value }: { value?: string }) => h("i", null, value) }));

import { ApplyTab } from "@/app/communities/apply-tab";
import { DuplicatesPanel } from "@/app/communities/duplicates-panel";
import { GridTab } from "@/app/communities/grid-tab";
import { PickupsTab } from "@/app/communities/pickups-tab";
import { COMMUNITIES_COPY } from "@/app/communities/copy";
import { CarrierTab } from "@/app/fulfillment/carrier-tab";
import { FULFILLMENT_COPY } from "@/app/fulfillment/copy";
import { GoodsAuditTab } from "@/app/products/goods-audit-tab";
import { GoodsTab } from "@/app/products/goods-tab";
import { PresaleTab } from "@/app/products/presale-tab";
import { PRODUCTS_COPY } from "@/app/products/copy";

const cc = COMMUNITIES_COPY.zh;
const fc = FULFILLMENT_COPY.zh;
const pc = PRODUCTS_COPY.zh;
const paged = (row: object) => ({ records: [row], total: 1 });

let host: HTMLDivElement, root: Root, client: QueryClient;
beforeEach(() => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  host = document.createElement("div");
  document.body.append(host);
  root = createRoot(host);
  client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  s.rows = {};
  s.calls = [];
  s.query = "";
});
afterEach(async () => {
  await act(async () => root.unmount());
  client.clear();
  host.remove();
});

const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
async function render(node: ReactNode) {
  await act(async () => root.render(h(QueryClientProvider, { client }, node)));
  await settle();
}
/** 取最后一个同名按钮：弹窗叠在详情抽屉上时，后挂载的就是最上面那层 */
const button = (label: string, within: ParentNode = document) =>
  [...within.querySelectorAll("button")].filter((b) => b.textContent === label).at(-1)!;
const click = async (label: string, within?: ParentNode) => {
  await act(async () => button(label, within).click());
  await settle();
};
async function pickFromMore(label: string) {
  const trigger = host.querySelector('tbody button[aria-haspopup="menu"]')!;
  await act(async () => trigger.dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", bubbles: true })));
  await act(async () => ([...document.querySelectorAll('[role="menuitem"]')].find((x) => x.textContent === label) as HTMLElement).click());
  await settle();
}
const topDialog = () => [...document.querySelectorAll('[role="dialog"]')].at(-1)!;
async function type(value: string) {
  const el = topDialog().querySelector("textarea,input") as HTMLInputElement;
  const proto = el.tagName === "TEXTAREA" ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  await act(async () => {
    Object.getOwnPropertyDescriptor(proto, "value")!.set!.call(el, value);
    el.dispatchEvent(new Event("input", { bubbles: true }));
  });
}
/** 弹窗已开、还没提交；要理由的先锁住按钮，填了才放行 */
async function confirmWith(label: string, reason?: string) {
  expect(s.calls).toEqual([]);
  if (reason !== undefined) {
    expect(button(label, topDialog()).disabled).toBe(true);
    await type(reason);
  }
  await click(label, topDialog());
}

const goods = (status: string) => ({
  goodsNo: "G1", title: { zh: "番茄", en: "Tomato" }, subtitle: { zh: "", en: "" }, status, merchantNo: "M1", merchantName: "商家甲",
  categoryNo: "C1", categoryName: "蔬菜", type: "NORMAL", images: [], createdAt: 0,
  skus: [{ skuNo: "K1", spec: "500g", prices: {}, stock: 1, sales: 0, status }],
});

it("商品审核：规格通过与驳回各自确认，驳回必须写理由", async () => {
  s.rows.listGoods = paged(goods("PENDING"));
  await render(h(GoodsTab, { c: pc, canAudit: true }));
  await click(pc.actionAudit);
  expect(topDialog().querySelector("input,textarea")).toBeNull();
  await click(pc.btnApprove);
  await confirmWith(pc.btnConfirmApprove);
  expect(s.calls).toEqual([["auditSku", "K1", true, undefined]]);

  s.calls = [];
  await click(pc.actionAudit);
  await click(pc.btnReject);
  await confirmWith(pc.btnConfirmReject, "图片不清晰");
  expect(s.calls).toEqual([["auditSku", "K1", false, "图片不清晰"]]);
});

it("强制下架整件商品：从「更多」进入，写了理由才提交", async () => {
  s.rows.listGoods = paged(goods("ON_SALE"));
  await render(h(GoodsTab, { c: pc, canAudit: true }));
  await pickFromMore(pc.btnForceOffGoods);
  await confirmWith(pc.btnConfirmForceOffGoods, "涉嫌违规");
  expect(s.calls).toEqual([["forceOffGoods", "G1", "涉嫌违规"]]);
});

it("从规格行强制下架走的是规格接口，不撤过审", async () => {
  s.rows.listGoods = paged(goods("ON_SALE"));
  await render(h(GoodsTab, { c: pc, canAudit: true }));
  await click(pc.actionView);
  await click(pc.btnForceOff);
  await confirmWith(pc.btnConfirmForceOff, "价格有误");
  expect(s.calls).toEqual([["forceOffSku", "K1", "价格有误"]]);
});

it("提审队列：通过与驳回是两个弹窗，通过的备注可以不填", async () => {
  s.rows.listGoodsAuditQueue = paged({ goodsNo: "G2", title: "黄瓜", type: "NORMAL", status: "PENDING", skus: [], images: [] });
  s.rows.goodsDraftPreview = null;
  await render(h(GoodsAuditTab, { c: pc, canAudit: true }));
  await click(pc.gaAction);
  await click(pc.gaApprove);
  await confirmWith(pc.gaApproveConfirm);
  expect(s.calls.map((x) => x.slice(0, 3))).toEqual([["auditGoods", "G2", true]]);

  s.calls = [];
  await click(pc.gaAction);
  await click(pc.gaReject);
  await confirmWith(pc.gaRejectConfirm, "类目不符");
  expect(s.calls).toEqual([["auditGoods", "G2", false, "类目不符"]]);
});

it("提审队列：草稿差异没读完或读失败，都不能通过，失败要说出来", async () => {
  s.rows.listGoodsAuditQueue = paged({ goodsNo: "G2", title: "黄瓜", type: "NORMAL", status: "PENDING", skus: [], images: [] });
  s.rows.goodsDraftPreview = new Promise(() => {});
  await render(h(GoodsAuditTab, { key: "loading", c: pc, canAudit: true }));
  await click(pc.gaAction);
  expect(button(pc.gaApprove).disabled).toBe(true);

  client.clear();
  s.rows.goodsDraftPreview = { then: (_: unknown, reject: (e: Error) => void) => reject(new Error("差异读不到")) };
  await render(h(GoodsAuditTab, { key: "failed", c: pc, canAudit: true }));
  await click(pc.gaAction);
  expect(topDialog().textContent).toContain("差异读不到");
  expect(button(pc.gaApprove).disabled).toBe(true);
  expect(button(pc.gaReject).disabled).toBe(false);
});

it("预售：额度清空或没填截单时间都不能存；填 0 是明确关掉", async () => {
  s.rows.listOversellSkus = [];
  s.rows.listSkus = paged({ skuNo: "K1", title: { zh: "番茄" }, merchantName: "甲", presaleQuota: 5, soldCount: 0 });
  await render(h(PresaleTab, { c: pc, canEdit: true }));
  await click(pc.actionEditPresale);
  const save = () => button(pc.save, topDialog());
  const set = async (id: string, value: string) => {
    const el = topDialog().querySelector<HTMLInputElement>(id)!;
    await act(async () => {
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(el, value);
      el.dispatchEvent(new Event("input", { bubbles: true }));
    });
  };
  expect(save().disabled).toBe(true); // 有额度、没有截单时间
  await set("#ps-cutoff", "2027-01-02T10:00");
  expect(save().disabled).toBe(false);
  await set("#ps-quota", "");
  expect(save().disabled).toBe(true);
  await set("#ps-quota", "8");
  await click(pc.save, topDialog());
  expect(s.calls).toEqual([["setSkuPresale", "K1", 8, new Date("2027-01-02T10:00").toISOString(), undefined]]);

  await click(pc.actionEditPresale);
  await set("#ps-quota", "0");
  expect(save().disabled).toBe(false);
});

it("停用快递公司要先确认", async () => {
  s.rows.listCarriers = ["SF", "ZTO"].map((carrier, i) => ({ carrier, name: carrier, priority: i, pickupCutoff: "18:00", slaHours: 48, enabled: true, codes: {} }));
  await render(h(CarrierTab, { c: fc, canEdit: true }));
  await pickFromMore(fc.actionCarrierOff);
  await confirmWith(fc.actionCarrierOff);
  expect(s.calls).toEqual([["setCarrierEnabled", "SF", false]]);
});

const apply = {
  applyNo: "CA1", name: "阳光里", merchantName: "商家甲", kind: "ESTATE", address: "福田路 1 号", regionCode: "440304001",
  regionPath: "", status: "PENDING", located: true, latE6: 1, lngE6: 1, submittedAt: 0,
};
it("社区提报：详情只读，通过带选定的区划，驳回必须写原因", async () => {
  s.rows.listCommunityApplies = paged(apply);
  await render(h(ApplyTab, { c: cc, canDecide: true }));
  await click(apply.name);
  expect(topDialog().querySelector("input,textarea,select")).toBeNull();
  await click(cc.btnApplyPass, topDialog());
  expect(topDialog().textContent).toContain("440304001");
  await click("suggest");
  await confirmWith(cc.applyApproveConfirm);
  expect(s.calls).toEqual([["decideCommunityApply", "CA1", true, { regionCode: "440309001", reason: "" }]]);
  expect(document.querySelector('[role="dialog"]')).toBeNull();

  s.calls = [];
  await pickFromMore(cc.btnApplyReject);
  await confirmWith(cc.applyRejectConfirm, "已有同名小区");
  expect(s.calls).toEqual([["decideCommunityApply", "CA1", false, { regionCode: "440304001", reason: "已有同名小区" }]]);
});
it("没有裁决权限时看不到通过与驳回", async () => {
  s.rows.listCommunityApplies = paged(apply);
  await render(h(ApplyTab, { c: cc, canDecide: false }));
  expect(button(cc.btnApplyPass)).toBeUndefined();
  expect(host.querySelector('tbody button[aria-haspopup="menu"]')).toBeNull();
});

const pickup = (status: string) => ({
  pickupNo: "P1", name: "东门点", type: "PLATFORM", status, communityName: "阳光里", arriveTime: "", openHours: "", serviceFeeRate: 150, address: "", latE6: 1,
});
it("自提点：驳回要理由，停用要确认，费率空着不能存", async () => {
  s.rows.listPickups = paged(pickup("PENDING"));
  await render(h(PickupsTab, { c: cc, canEdit: true }));
  await pickFromMore(cc.btnPickupReject);
  await confirmWith(cc.btnPickupReject, "地址不对");
  expect(s.calls).toEqual([["decidePickup", "P1", false, "地址不对"]]);

  s.calls = [];
  s.rows.listPickups = paged(pickup("ACTIVE"));
  await act(async () => { await client.invalidateQueries(); });
  await pickFromMore(cc.btnSuspend);
  await confirmWith(cc.btnSuspend);
  expect(s.calls).toEqual([["setPickupStatus", "P1", "SUSPENDED"]]);

  s.calls = [];
  await pickFromMore(cc.feeEdit);
  await type("");
  expect(button(cc.save, topDialog()).disabled).toBe(true);
  await type("200");
  await confirmWith(cc.save);
  expect(s.calls).toEqual([["setPickupServiceFee", "P1", 200]]);
});

it("社区网格沿用链接上的筛选，清空归属要确认", async () => {
  s.query = "opened=false&region=440309";
  s.rows.duplicateCommunities = [];
  s.rows.listCommunities = paged({ communityNo: "C1", name: "阳光里", city: "", grid: "", opened: true, fenceRadius: 500, pickupCount: 0, regionCode: "440304001", regionPath: "福田", createdAt: 0 });
  await render(h(GridTab, { c: cc, canEdit: true }));
  expect(client.getQueryCache().findAll({ queryKey: ["communities"] }).map((q) => q.queryKey[1]))
    .toContainEqual(expect.objectContaining({ opened: "false", regionPrefix: "440309", page: 1 }));
  await pickFromMore(cc.regionClear);
  await confirmWith(cc.regionClear);
  expect(s.calls).toEqual([["setCommunityRegion", "C1", ""]]);
});

it("合并重复社区要先确认，方向不能反", async () => {
  s.rows.duplicateCommunities = [{ left: { communityNo: "L", name: "左" }, right: { communityNo: "R", name: "右" }, reason: "SAME_NAME" }];
  await render(h(DuplicatesPanel, { c: cc, canMerge: true }));
  await click(cc.dupKeepLeft);
  await confirmWith(cc.dupConfirmOk);
  expect(s.calls).toEqual([["mergeCommunities", "R", "L"]]);
});
