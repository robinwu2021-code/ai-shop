// @vitest-environment happy-dom
// 商家与门店两页：详情只看；每个写动作先弹窗、确认才提交，且参数与拆分前一致。
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { act, createElement as h, type ReactNode } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";

const s = vi.hoisted(() => {
  const w = () => vi.fn();
  return {
    merchants: [] as unknown[], stores: [] as unknown[], audits: [] as unknown[], qrcodes: [] as unknown[],
    verify: w(), status: w(), restore: w(), business: w(), close: w(), grant: w(), quota: w(), planDef: w(),
    deposit: w(), funds: w(), payQuota: w(), mode: w(), audit: w(), reissue: w(), print: w(),
    confirmPay: w(), declinePay: w(), purchase: w(), offer: w(), reserve: w(), upload: w(),
  };
});
const page = (records: unknown[]) => ({ records, total: records.length });
const PLAN = { merchantNo: "M1", merchantName: "甲商家", planCode: "PRO", planName: "PRO", status: "ACTIVE", storeQuota: 3, staffQuota: 5 };
const DEF = { planCode: "PRO", name: "专业版", storeQuota: 3, staffQuota: 5, crossStoreStats: true, trialDays: 14, enabled: true, subscriberCount: 2 };
const OFFER = { offerNo: "OF1", planCode: "PRO", name: "年付", days: 365, storeQuota: 3, staffQuota: 5, price: { currency: "TWD", minor: 9900 }, enabled: true, version: 4, catalog: { skuVersionNo: "SV1", entitlementCodes: [] } };
vi.mock("next/navigation", () => ({ useRouter: () => ({ replace: vi.fn() }), useSearchParams: () => new URLSearchParams() }));
vi.mock("@/lib/use-can", () => ({ useCan: () => () => true }));
vi.mock("@/lib/notify", () => ({ notify: { success: vi.fn(), error: vi.fn(), info: vi.fn() } }));
vi.mock("@/components/offline/cash-refunds", () => ({ CashRefundsSection: () => null }));
vi.mock("@/app/mall/order-drawer", () => ({ ReceiptDocumentationSection: () => null }));
vi.mock("@/lib/api", () => ({ api: {
  listMerchants: async () => page(s.merchants), listStores: async () => page(s.stores), listCommunities: async () => page([]),
  listViolations: async () => page([]), setMerchantVerified: s.verify, setMerchantStatus: s.status,
  restoreStore: s.restore, setStoreBusinessState: s.business, closeStore: s.close,
  merchantPlans: async () => page([PLAN]), planDefs: async () => [DEF], planUpgradeSignals: async () => [],
  grantPlan: s.grant, overridePlanQuota: s.quota, savePlanDef: s.planDef,
  entityPlanOffers: async () => [OFFER], saveEntityPlanOffer: s.offer, entityPlanPurchases: async () => [], entityPlanPurchase: s.purchase,
  confirmEntityPlanPurchase: s.confirmPay, declineEntityPlanPurchase: s.declinePay,
  reserveEntityPlanEvidence: s.reserve, uploadEntityPlanEvidence: s.upload,
  merchantDeposit: async () => ({ paidMinor: 0, frozenMinor: 0, availableMinor: 0, requiredMinor: 0, singleOrderLimitMinor: 0, dailyAmountLimitMinor: 0, sufficient: true }),
  depositTxns: async () => [], getMerchant: async () => ({ fundsMode: "AGGREGATED" }),
  payQuotas: async () => [{ storeNo: "S1", limitMinor: 0, usedMinor: 0 }],
  storeModes: async () => [
    { storeNo: "S1", storeName: "一店", businessMode: "THIRD_PARTY", payMerchantNo: "P1" },
    { storeNo: "S2", storeName: "二店", businessMode: "SELF_OPERATED", payMerchantNo: null },
  ],
  addDepositTxn: s.deposit, setFundsMode: s.funds, setPayQuota: s.payQuota, setStoreBusinessMode: s.mode,
  listStoreAudits: async () => page(s.audits), decideStoreAudit: s.audit,
  listStoreQrcodes: async () => page(s.qrcodes), reissueStoreQrcode: s.reissue, recordQrcodePrint: s.print,
} }));
import { ApiError } from "@/lib/api/error";
import { MERCHANTS_COPY } from "@/app/merchants/copy";
import { PLAN_PURCHASES_COPY } from "@/app/merchants/plan-purchases-copy";
import { STORES_COPY } from "@/app/stores/copy";
import { MerchantListTab } from "@/app/merchants/merchant-list-tab";
import { StoresTab } from "@/app/merchants/stores-tab";
import { BanTab } from "@/app/merchants/ban-tab";
import { PlansTab } from "@/app/merchants/plans-tab";
import { PlanDefsTab } from "@/app/merchants/plan-defs-tab";
import { PlanOffersDrawer } from "@/app/merchants/plan-offers";
import { EntityPlanPurchaseDetail } from "@/app/merchants/plan-purchases";
import { MerchantAdmission } from "@/app/merchants/admission-merchant";
import { AuditTab } from "@/app/stores/audit-tab";
import { QrcodeTab } from "@/app/stores/qrcode-tab";

const c = MERCHANTS_COPY.zh, sc = STORES_COPY.zh, pc = PLAN_PURCHASES_COPY.zh;
let host: HTMLDivElement, root: Root, client: QueryClient;
const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 25)); });
const mount = async (node: ReactNode) => { await act(async () => root.render(h(QueryClientProvider, { client }, node))); await settle(); };
const dialogs = () => [...document.querySelectorAll<HTMLElement>('[role="dialog"]')];
/** 最上层那个弹窗 */
const top = () => dialogs().at(-1)!;
const find = (text: string, scope: ParentNode) => [...scope.querySelectorAll("button")].find((b) => b.textContent === text)!;
const click = async (el: HTMLElement) => { await act(async () => el.click()); await settle(); };
const clickIn = (text: string, scope: ParentNode) => click(find(text, scope));
/** 弹窗底栏最后一个按钮 = 提交 */
const submit = () => [...top().querySelectorAll("button")].filter((b) => b.textContent).at(-1)!;
const type = async (el: Element, value: string) => {
  await act(async () => {
    Object.getOwnPropertyDescriptor(Object.getPrototypeOf(el), "value")!.set!.call(el, value);
    el.dispatchEvent(new Event(el.tagName === "SELECT" ? "change" : "input", { bubbles: true }));
  });
};
const menu = async (row = 0) => {
  const trigger = document.querySelectorAll<HTMLButtonElement>('tbody button[aria-haspopup="menu"]')[row];
  await act(async () => { trigger.focus(); trigger.dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", bubbles: true })); });
  await settle();
  return [...document.querySelectorAll<HTMLElement>('[role="menuitem"]')];
};
const pick = async (text: string) => click((await menu()).find((i) => i.textContent === text)!);

beforeEach(() => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  localStorage.clear();
  for (const v of Object.values(s)) if (typeof v === "function") v.mockReset().mockResolvedValue({});
  s.merchants = [{ merchantNo: "M1", name: "甲商家", status: "ACTIVE", verified: true, createdAt: 0, communityNos: [], categoryCodes: [], breachCount: 0 }];
  s.stores = [{ storeNo: "S1", name: "一店", merchantNo: "M1", merchantName: "甲商家", status: "ACTIVE", lifecycle: "ACTIVE", businessState: "OPEN", offline: false, acceptingOrders: true }];
  s.audits = [{ auditNo: "A1", merchantName: "甲商家", kind: "ANNOUNCEMENT", content: "今日特价", hits: [], submittedAt: 0, status: "PENDING" }];
  s.qrcodes = [{ merchantNo: "M1", merchantName: "甲商家", storeNo: "S1", storeName: "一店", code: "C1", scanCount: 0 }];
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
});
afterEach(async () => { await act(async () => root.unmount()); client.clear(); host.remove(); });

it("撤销认证标：确认才提交", async () => {
  await mount(h(MerchantListTab, { c }));
  await pick(c.actionRevokeVerify);
  expect(s.verify).not.toHaveBeenCalled();
  await click(submit());
  expect(s.verify).toHaveBeenCalledWith("M1", false);
});

it("停业：理由必填，确认才提交", async () => {
  await mount(h(StoresTab, { c }));
  await pick(c.stBtnPause);
  expect(submit().disabled).toBe(true);
  await type(top().querySelector("input")!, " 证照过期 ");
  expect(s.business).not.toHaveBeenCalled();
  await click(submit());
  expect(s.business).toHaveBeenCalledWith("S1", "PAUSED", "证照过期");
});

it("关店被前置检查拦下时，收起确认框并列出未清事项", async () => {
  s.close.mockRejectedValue(new ApiError(70111, "blocked", { blockers: [{ type: "OPEN_ORDERS", count: 7 }] }));
  await mount(h(StoresTab, { c }));
  await pick(c.stBtnClose);
  await type(top().querySelector("input")!, "租约到期");
  await click(submit());
  expect(s.close).toHaveBeenCalledWith("S1", "租约到期");
  expect(dialogs()).toHaveLength(1);
  expect(top().textContent).toContain("7");
  expect(top().querySelector("input")).toBeNull();
});

it("解除下线只对被下线的店出现，确认才提交", async () => {
  await mount(h(StoresTab, { c }));
  expect((await menu()).some((i) => i.textContent === c.stBtnRestore)).toBe(false);
  await act(async () => root.unmount()); root = createRoot(host); client.clear();
  s.stores = [{ ...(s.stores[0] as object), status: "SUSPENDED" }];
  await mount(h(StoresTab, { c }));
  await pick(c.stBtnRestore);
  expect(s.restore).not.toHaveBeenCalled();
  await click(submit());
  expect(s.restore).toHaveBeenCalledWith("S1");
});

it("解封：确认才提交", async () => {
  s.merchants = [{ ...(s.merchants[0] as object), status: "SUSPENDED" }];
  await mount(h(BanTab, { c, canBan: true }));
  await clickIn(c.actionUnban, host);
  expect(s.status).not.toHaveBeenCalled();
  await click(submit());
  expect(s.status).toHaveBeenCalledWith("M1", "ACTIVE", c.unbanRemark);
});

it("套餐详情只读；授予与额度各一个弹窗", async () => {
  await mount(h(PlansTab, { c }));
  await clickIn(c.plDetail, host);
  expect(top().querySelector("input,select,textarea")).toBeNull();
  await clickIn(c.plSecGrant, top());
  expect(submit().disabled).toBe(true);
  expect(top().querySelector("#pl-store-quota")).toBeNull();
  await type(top().querySelector("#pl-months")!, "3");
  await type(top().querySelector("#pl-grant-reason")!, "协议赠送");
  expect(s.grant).not.toHaveBeenCalled();
  await click(submit());
  expect(s.grant).toHaveBeenCalledWith({ merchantNo: "M1", planCode: "PRO", months: 3, reason: "协议赠送" });
});

it("额度覆盖：清空表示回到档位快照，不是 0", async () => {
  await mount(h(PlansTab, { c }));
  await pick(c.plSecQuota);
  await type(top().querySelector("#pl-store-quota")!, "");
  await type(top().querySelector("#pl-quota-reason")!, "恢复默认");
  expect(s.quota).not.toHaveBeenCalled();
  await click(submit());
  expect(s.quota).toHaveBeenCalledWith({ merchantNo: "M1", storeQuota: null, staffQuota: 5, reason: "恢复默认" });
});

it("档位停售：整行原值带回，只翻转在售", async () => {
  await mount(h(PlanDefsTab, { c }));
  await pick(c.plDefRetire);
  expect(s.planDef).not.toHaveBeenCalled();
  await click(submit());
  expect(s.planDef).toHaveBeenCalledWith({ planCode: "PRO", storeQuota: 3, staffQuota: 5, crossStoreStats: true, trialDays: 14, enabled: false });
});

it("报价停售：发报价原值与版本号", async () => {
  await mount(h(PlanOffersDrawer, { entityNo: "M1", entityName: "甲商家", onClose: vi.fn() }));
  await pick(pc.disable);
  expect(s.offer).not.toHaveBeenCalled();
  await click(submit());
  expect(s.offer).toHaveBeenCalledWith("M1", {
    offerNo: "OF1", skuVersionNo: "SV1", planCode: "PRO", name: "年付", days: 365,
    price: { currency: "TWD", minor: 9900 }, currency: "TWD", expectedVersion: 4, enabled: false,
  });
});

const ORDER = {
  orderNo: "O1", requestNo: "R1", entityNo: "M1", storeNo: "S1", offer: OFFER, status: "SUBMITTED", purchaseSource: "MERCHANT", actions: [],
  claims: [{ claimNo: "CL1", status: "SUBMITTED", declaration: { amount: { currency: "TWD", minor: 9900 }, evidenceKey: "E0" }, reviewNote: "" }],
};
const detail = (onChanged = vi.fn()) => h(EntityPlanPurchaseDetail, { order: ORDER as never, onChanged });

it("拒绝付款申报：理由必填，确认才提交", async () => {
  await mount(detail());
  await clickIn(pc.decline, host);
  expect(submit().disabled).toBe(true);
  await type(top().querySelector("input")!, "金额不符");
  expect(s.declinePay).not.toHaveBeenCalled();
  await click(submit());
  expect(s.declinePay).toHaveBeenCalledWith("M1", "O1", "CL1", "金额不符");
});

it("确认到账：缺项不提交；结果未知时收起弹窗、留下查询入口", async () => {
  s.reserve.mockResolvedValue({ assetKey: "EV1" });
  s.confirmPay.mockRejectedValue(new Error("timeout"));
  await mount(detail());
  await clickIn(pc.confirm, host);
  await click(submit());
  expect(s.confirmPay).not.toHaveBeenCalled();
  expect(top().querySelector('[role="alert"]')).not.toBeNull();
  const input = (label: string) => top().querySelector(`[aria-label="${label}"]`)!;
  await type(input(pc.price), "99");
  await type(input(pc.paidAt), "2026-12-01T10:00:00");
  await type(input(pc.reference), "BANK-1");
  await type(input(pc.reason), "已核对");
  const file = input(pc.proof);
  Object.defineProperty(file, "files", { value: [new File(["x"], "a.png", { type: "image/png" })] });
  await act(async () => { file.dispatchEvent(new Event("change", { bubbles: true })); }); await settle();
  expect(s.reserve).toHaveBeenCalledWith("M1", "O1", "PLATFORM_RECEIPT");
  await click(submit());
  expect(s.confirmPay).toHaveBeenCalledTimes(1);
  expect(s.confirmPay).toHaveBeenCalledWith("M1", "O1", expect.objectContaining({
    claimNo: "CL1", amount: { currency: "TWD", minor: 9900 }, bankReference: "BANK-1", evidenceKey: "EV1", reason: "已核对",
  }));
  expect(dialogs()).toHaveLength(0);
  expect(find(pc.lookup, host)).toBeDefined();
  expect(find(pc.confirm, host)).toBeUndefined();
});

const admission = (merchantNo = "M1") => h(MerchantAdmission, { c, merchantNo, canEditPolicy: true, canEditMode: true });

it("记保证金：结果不明时只能原样重发同一笔，换商家与下一笔都换新键", async () => {
  s.deposit.mockRejectedValueOnce(new Error("timeout"));
  const record = async () => {
    await clickIn(c.adAddTxn, host);
    expect(submit().disabled).toBe(true);
    await type(top().querySelector("#ad-amount")!, "19.99");
    await click(submit());
  };
  const key = (n: number) => s.deposit.mock.calls[n][0].requestNo;
  await mount(admission());
  await record();
  expect(s.deposit).toHaveBeenCalledWith(expect.objectContaining({ merchantNo: "M1", txnType: "PAY", amountMinor: 1999, reason: undefined }));
  await click([...top().querySelectorAll("button")].filter((b) => b.textContent).at(-2)!); // 取消
  await mount(admission("M2")); await record();
  expect(key(1)).not.toBe(key(0));
  await mount(admission("M1"));
  expect(host.textContent).toContain("请求号和内容已保留");
  await clickIn(c.adAddTxn, host);
  expect(top().querySelector("#ad-amount")).toBeNull();
  await click(submit());
  expect(s.deposit.mock.calls[2][0]).toEqual(s.deposit.mock.calls[0][0]);
  await record();
  expect(key(3)).not.toBe(key(2));
});

it("收款额度按行设置：元换算成分", async () => {
  await mount(admission());
  await clickIn(c.adQuotaSet, host.querySelector("tbody tr button")!.closest("table")!);
  await type(top().querySelector("#ad-quota")!, "50");
  expect(s.payQuota).not.toHaveBeenCalled();
  await click(submit());
  expect(s.payQuota).toHaveBeenCalledWith({ merchantNo: "M1", storeNo: "S1", quotaLimitMinor: 5000 });
});

it("资金路径与经营模式：确认才切；没有收款号不能切第三方", async () => {
  await mount(admission());
  await clickIn(c.fundsSwitch, host);
  expect(s.funds).not.toHaveBeenCalled();
  await click(submit());
  expect(s.funds).toHaveBeenCalledWith({ merchantNo: "M1", fundsMode: "DIRECT" });
  const rows = [...host.querySelectorAll("tr")];
  const row = (name: string) => rows.find((r) => r.textContent!.includes(name))!;
  expect(find(c.adSwitchThirdParty, row("二店")).disabled).toBe(true);
  await clickIn(c.adSwitchSelfOperated, row("一店"));
  expect(s.mode).not.toHaveBeenCalled();
  await click(submit());
  expect(s.mode).toHaveBeenCalledWith({ storeNo: "S1", businessMode: "SELF_OPERATED" });
});

it("店招审核：详情只读，通过与驳回各一个确认框", async () => {
  await mount(h(AuditTab, { c: sc, canAudit: true }));
  await clickIn(sc.actionView, host);
  expect(top().querySelector("input,textarea")).toBeNull();
  await clickIn(sc.btnReject, top());
  expect(submit().disabled).toBe(true);
  await type(top().querySelector("input")!, "含联系方式");
  expect(s.audit).not.toHaveBeenCalled();
  await click(submit());
  expect(s.audit).toHaveBeenCalledWith("A1", false, "含联系方式");
  await clickIn(sc.btnPass, host);
  // 从操作列直接通过时，确认框里要看得到内容本身
  expect(top().textContent).toContain("今日特价");
  expect(s.audit).toHaveBeenCalledTimes(1);
  await click(submit());
  expect(s.audit.mock.calls[1].slice(0, 2)).toEqual(["A1", true]);
});

it("没有审核权限时不出现通过与驳回", async () => {
  await mount(h(AuditTab, { c: sc, canAudit: false }));
  await clickIn(sc.actionView, host);
  expect(find(sc.btnPass, document)).toBeUndefined();
  expect(find(sc.btnReject, document)).toBeUndefined();
  expect(host.querySelector('[aria-haspopup="menu"]')).toBeNull();
});

it("换码要写原因；登记印量不收 0", async () => {
  await mount(h(QrcodeTab, { c: sc, canExport: true }));
  await pick(sc.reissueAction);
  expect(top().textContent).toContain(sc.reissueWarn);
  expect(submit().disabled).toBe(true);
  await type(top().querySelector("input")!, "物料外泄");
  expect(s.reissue).not.toHaveBeenCalled();
  await click(submit());
  expect(s.reissue).toHaveBeenCalledWith({ merchantNo: "M1", storeNo: "S1", reason: "物料外泄" });
  await clickIn(sc.printAction, host);
  await type(top().querySelector("#print-qty")!, "0");
  expect(submit().disabled).toBe(true);
  await type(top().querySelector("#print-qty")!, "200");
  await click(submit());
  expect(s.print).toHaveBeenCalledWith({ merchantNo: "M1", storeNo: "S1", qty: 200, size: undefined, remark: undefined });
});
