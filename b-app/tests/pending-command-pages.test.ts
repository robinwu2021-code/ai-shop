// @vitest-environment happy-dom
/**
 * 「幂等键＋落盘＋重试」各页的现有行为，快照取自换成公共件之前的旧代码。
 *
 * 录的是落盘与发请求的先后和内容：设备上已有的待确认记录、重试用的键、哪些错误码会清掉记录，
 * 都不许因为重构而变。这里变了就是收款口径变了，不要直接 `vitest -u`。
 */
import "./component-setup";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import { createPinia, setActivePinia } from "pinia";
import type { Component } from "vue";

const m = vi.hoisted(() => ({
  hooks: { load: [] as ((q: Record<string, string>) => void)[], show: [] as (() => void)[] },
  api: {} as Record<string, ReturnType<typeof import("vitest").vi.fn>>,
  keys: 0,
}));
vi.mock("@dcloudio/uni-app", () => ({
  onLoad: (f: (q: Record<string, string>) => void) => { m.hooks.load.push(f); },
  onShow: (f: () => void) => { m.hooks.show.push(f); },
  onHide: () => {},
}));
vi.mock("vue-i18n", () => ({ useI18n: () => ({ t: (s: string) => s, te: () => false }) }));
vi.mock("@/api", () => ({ api: new Proxy({}, { get: (_t, name: string) => m.api[name] }) }));
vi.mock("@/stores/merchant", () => ({ useMerchantStore: () => ({ storeNo: "S1", profile: { merchantNo: "M1" },
  can: () => true, ensureStores: async () => {}, ensureScope: async () => {} }) }));
vi.mock("@ai-shop/ui/prompt", async () => ({ ...await vi.importActual("@ai-shop/ui/prompt"), prompt: async () => "ok", confirm: async () => true }));
vi.mock("@shared/net/http-client", async () => ({ ...await vi.importActual("@shared/net/http-client"),
  idempotencyKey: () => `KEY${++m.keys}` }));

import { ApiError } from "@shared/net/http-client";
import Activity from "@/pages/stored-value-activity-edit/index.vue";
import Approval from "@/pages/stored-value-approval/index.vue";
import BrandChange from "@/pages/brand-detail/components/BrandChangeSheet.vue";
import Consumption from "@/pages/stored-value/components/StoredValueConsumptionSheet.vue";
import Issuer from "@/pages/stored-value-issuer/index.vue";
import LegacyRecharge from "@/pages/stored-value-recharge/LegacyRecharge.vue";
import MallAfterSale from "@/pages/biz-mall-order/MallAfterSale.vue";
import PlanEdit from "@/pages/stored-value-plan-edit/index.vue";
import Policy from "@/pages/stored-value-policy/index.vue";
import Recharge from "@/pages/stored-value/components/StoredValueRechargeSheet.vue";
import Settlement from "@/pages/stored-value-settlement/index.vue";
import SettlementDetail from "@/pages/stored-value-settlement-detail/index.vue";

const NOW = Date.parse("2026-12-25T00:00:00Z");
const empty = { records: [], items: [], nextCursor: null };
const rules = { allowIssue: true, requireApproval: true, maxBonusBps: 2000, maxPaidMinor: 100000, maxBonusMinor: 20000,
  maxActiveDays: 365, maxOutstandingMinor: 1000000 };
const policy = { policyNo: "P1", revision: 4, targetType: "SPACE", targetNo: "M1", currency: "CNY", rules };
const definition = { name: "Offer", scene: "RECHARGE", templateCode: "AP008", templateVersion: 1, currency: "CNY",
  schedule: { startAt: "2026-12-24T00:00:00Z", endAt: "2027-01-24T00:00:00Z", zone: "Asia/Shanghai" },
  rule: { tiers: [{ tierNo: "T1", payAmountMinor: 10000, bonusAmountMinor: 2000 }] } };
const approval = { approvalNo: "AP1", linkNo: "L1", activityNo: "A1", storeNo: "S1", status: "PENDING", revision: 2, reason: null, definition };
const issuer = { issuerNo: "I1", name: "Brand", status: "DRAFT", settlementEntityNo: "E1", revision: 5, currency: "CNY",
  collectionMode: "CENTRALIZED", clearingMode: "PRINCIPAL_COMPONENT", debitAllocationMode: "PRO_RATA", marketZone: "Asia/Shanghai",
  routes: [{ paymentMerchantNo: null, entityNo: "E1", storeNo: null, channel: "MERCHANT_OFFLINE", scene: "OFFLINE" }] };
const bill = { billNo: "B1", currency: "CNY", status: "RECONCILED", billKind: "CROSS_ENTITY", payableMinor: 10000,
  registeredPaymentMinor: 0, confirmedReceiptMinor: 0, revision: 3 };
const plan = { planNo: "P1", versionNo: "V1", storeNo: "S1", name: "Plan", currency: "CNY", paidAmountMinor: 10000,
  bonusAmountMinor: 3000, totalAmountMinor: 13000, status: "ACTIVE" };
const customer = { customerRef: "REF", expiresAt: "2026-12-25T01:00:00Z", displayName: "Lin", phoneMasked: "138", memberNo: "MEM1",
  pendingScope: "PERSON", maskedName: "L*" };
const credited = { rechargeNo: "R1", status: "CREDITED", revision: 2, storeNo: "S1", currency: "CNY", creditedTotalMinor: 13000 };
const service = { serviceOrderNo: "SO1", status: "WAIT_AUTH", items: [], payment: null, confirmation: { orderRevision: 1 } };
const activityState = (status: string, state: string | null) => ({ activity: { activityNo: "A1", revision: 1, status, definition },
  submission: state ? { state, draftRevisionNo: "1" } : null });

type Vm = Record<string, unknown> & Record<string, (...a: unknown[]) => Promise<void>>;
interface Command {
  name: string;
  page: Component;
  props?: object;
  query?: Record<string, string>;
  /** 会记进录像的请求；第一个是被测的那条命令，失败由它抛出 */
  sends: string[];
  ok: unknown;
  setup?: () => void;
  start: (vm: Vm) => Promise<unknown> | unknown;
  retry: (vm: Vm) => Promise<unknown> | unknown;
  /** 界面据它显示「待确认」的变量 */
  pending: string;
}

const COMMANDS: Command[] = [
  { name: "储值充值", page: Recharge, props: { visible: true, source: { type: "MEMBER", memberNo: "MEM1" } }, pending: "pending",
    sends: ["mSvConfirmOffline", "mSvResolveRecharge", "mSvCancelCreate"], ok: credited,
    start: (vm) => { vm.selected = plan as never; return vm.submit!(); }, retry: (vm) => vm.submit!() },
  { name: "储值充值（旧页）", page: LegacyRecharge, pending: "pending",
    sends: ["mSvCreateRecharge", "mSvSubmit", "mSvReceive", "mSvResolveRecharge", "mSvRecharge"], ok: { ...credited, status: "WAIT_COLLECTION" },
    setup: () => { m.api.mSvSubmit!.mockResolvedValue({ ...credited, status: "SUBMITTED" }); m.api.mSvReceive!.mockResolvedValue(credited); },
    start: (vm) => { Object.assign(vm, { customer, selected: plan, receipt: "RC1" }); return vm.advance!(); }, retry: (vm) => vm.advance!() },
  { name: "储值消费", page: Consumption, pending: "original",
    props: { visible: true, customer, wallet: { scopeType: "STORE", issuerRef: "IR", accountRef: "AR", canRedeem: true, currency: "CNY" } },
    sends: ["mSvConsumptionPreview", "mSvConsumptionResolve", "mSvConsumptionOrder"], ok: { service, quote: { redeemable: true } },
    start: (vm) => { vm.counts = { SKU1: 2 } as never; return vm.preview!(); }, retry: (vm) => vm.preview!() },
  { name: "新建储值方案", page: PlanEdit, query: {}, sends: ["mSvCreatePlan"], ok: { planNo: "P1" }, pending: "pending",
    start: (vm) => { Object.assign(vm, { name: "Plan", paid: "100", bonus: "30" }); return vm.save!(); }, retry: (vm) => vm.save!() },
  { name: "活动保存", page: Activity, query: { m: "M1", s: "S1", a: "A1" }, sends: ["mSvActivitySave", "mSvActivity"], pending: "pending",
    ok: { activityNo: "A1", revision: 1, status: "DRAFT", definition }, start: (vm) => vm.execute!(false), retry: (vm) => vm.execute!() },
  { name: "活动提交", page: Activity, query: { m: "M1", s: "S1", a: "A1" }, sends: ["mSvActivitySubmit", "mSvActivitySave", "mSvActivity"],
    pending: "pending", ok: { state: "PENDING_APPROVAL", draftRevisionNo: "1" }, start: (vm) => vm.execute!(true), retry: (vm) => vm.execute!() },
  { name: "活动停止", page: Activity, query: { m: "M1", b: "B1", a: "A1" }, sends: ["mSvBrandActivityStop", "mSvBrandActivity"],
    pending: "pending", ok: { state: "STOPPED", draftRevisionNo: "1" },
    setup: () => { m.api.mSvBrandActivity!.mockResolvedValue(activityState("RUNNING", "ACTIVE")); },
    start: (vm) => vm.execute!(false, true), retry: (vm) => vm.execute!() },
  { name: "活动复制", page: Activity, query: { m: "M1", s: "S1", a: "A1" }, sends: ["mSvActivityCopy", "mSvActivity"], pending: "pending",
    ok: { activityNo: "A2" }, setup: () => { m.api.mSvActivity!.mockResolvedValue(activityState("RUNNING", "ACTIVE")); },
    start: (vm) => vm.copy!(), retry: (vm) => vm.execute!() },
  { name: "活动审批", page: Approval, query: { m: "M1" }, sends: ["mSvApprovalDecide", "mSvApproval"], pending: "pending",
    ok: { ...approval, status: "APPROVED", revision: 3 },
    start: async (vm) => { await vm.open!(approval); vm.reason = "Reviewed" as never; await vm.decide!("APPROVE"); }, retry: (vm) => vm.decide!("APPROVE") },
  { name: "储值规则", page: Policy, query: { m: "M1" }, sends: ["mSvPolicyEdit"], ok: policy, pending: "pending",
    start: async (vm) => { await vm.edit!(policy); await vm.save!(); }, retry: (vm) => vm.save!() },
  { name: "生成结算单", page: Settlement, query: { m: "M1", issuer: "I1" }, sends: ["mSvSettlementGenerate"], ok: { bills: [] }, pending: "pending",
    start: (vm) => { Object.assign(vm, { from: "2026-11-01", to: "2026-12-01" }); return vm.generate!(); }, retry: (vm) => vm.generate!() },
  { name: "登记结算付款", page: SettlementDetail, query: { m: "M1", bill: "B1" }, sends: ["mSvSettlementRegister", "mSvSettlementPaymentResolution"],
    ok: { paymentNo: "P1" }, pending: "pending",
    start: async (vm) => { await vm.open!("register", "PAYER"); Object.assign(vm, { amount: "10", reference: "PRIVATE" }); await vm.execute!(); },
    retry: (vm) => { vm.reference ||= "PRIVATE" as never; return vm.execute!(); } },
  { name: "结算争议", page: SettlementDetail, query: { m: "M1", bill: "B1" }, sends: ["mSvSettlementDispute"], ok: {}, pending: "pending",
    start: async (vm) => { await vm.open!("dispute", "PAYEE"); vm.reason = "wrong" as never; await vm.execute!(); }, retry: (vm) => vm.execute!() },
  { name: "发行方配置", page: Issuer, query: { b: "B1", m: "M1" }, sends: ["mSvIssuerVersion"], ok: { ...issuer, revision: 6 }, pending: "pending",
    start: (vm) => vm.save!(), retry: (vm) => vm.save!() },
  { name: "品牌启用", page: Issuer, query: { b: "B1", m: "M1" }, sends: ["mSvBrandActivate"], ok: {}, pending: "activation",
    start: (vm) => vm.activateBrand!(), retry: (vm) => vm.activateBrand!() },
  { name: "涉资金换品牌", page: BrandChange, props: { visible: true, managementNo: "M1", storeNo: "S1", currentFinancial: true },
    sends: ["mSvFinancialBrandStart", "mSvFinancialBrandOriginal"], ok: { state: "COMPLETED", changeNo: "C1" }, pending: "financialPending",
    start: async (vm) => { await vm.choose!("B2"); await vm.confirm!(); }, retry: (vm) => vm.confirm!() },
  { name: "商城售后", page: MallAfterSale, props: { storeNo: "S1", orderNo: "O1", detail: {} }, sends: ["mMallRefund"], ok: {}, pending: "pending",
    start: async (vm) => { await vm.prepare!(["SP1"]); await vm.submit!(); }, retry: (vm) => vm.submit!() },
];

let disk: Map<string, unknown>;
let tape: string[];
let writeFails: boolean;
let wrapper: VueWrapper | undefined;
const show = (v: unknown) => typeof v === "string" ? v : `object:${JSON.stringify(v)}`;

beforeEach(() => {
  setActivePinia(createPinia());
  vi.useFakeTimers({ toFake: ["Date", "setTimeout", "clearTimeout"], now: NOW });
  vi.spyOn(Math, "random").mockReturnValue(0.5);
  disk = new Map(); tape = []; writeFails = false; m.keys = 0;
  Object.assign(uni, {
    getStorageSync: vi.fn((k: string) => disk.get(k) ?? ""),
    setStorageSync: vi.fn((k: string, v: unknown) => {
      if (writeFails) { tape.push(`存失败 ${k}`); throw new Error("quota"); }
      disk.set(k, typeof v === "string" ? v : JSON.parse(JSON.stringify(v))); tape.push(`存 ${k} = ${show(v)}`);
    }),
    removeStorageSync: vi.fn((k: string) => { if (disk.delete(k)) tape.push(`清 ${k}`); }),
    showToast: vi.fn(), redirectTo: vi.fn(),
  });
  const reads: Record<string, unknown> = {
    mManagementContext: { actorKey: "MCH:A" }, mSvContext: { currency: "CNY", currencyScale: 2 },
    mSvPolicies: [policy], mSvPolicyTargets: [{ type: "SPACE", no: "M1", name: "Space", canManage: true }],
    mSvActivityContext: { currency: "CNY", currencyScale: 2, canManage: true, canPublish: true },
    mSvActivityPresets: { records: [{ templateCode: "AP008", templateVersion: 1, name: "T", enabled: true, available: true }] },
    mSvActivitySchedule: definition.schedule, mSvActivityCheck: { allowed: true }, mSvActivity: activityState("DRAFT", null),
    mSvActivitySave: { activityNo: "A1", revision: 1, status: "DRAFT", definition },
    mSvApprovals: { ...empty, records: [approval] }, mSvApproval: approval,
    mSvFinanceResources: [{ issuerNo: "I1", name: "I", currency: "CNY", canGenerate: true }],
    mSvFinanceCapability: { settlementReady: true, crossEntityReady: true }, mSvSettlementBills: empty,
    mSvSettlementBill: bill, mSvSettlementActions: { payerActions: ["sv.settlement.payment.register"], payeeActions: ["sv.settlement.dispute"] },
    mSvSettlementItems: empty, mSvSettlementPayments: empty, mSvSettlementEvents: empty,
    mSvSettlementPaymentResolution: { found: false, payment: null },
    mSvIssuer: { issuer }, mSvBrandCapability: { ready: true }, mBrand: { status: "ACTIVE" }, mSvIssuerImpact: { allowed: true, blockers: [] },
    mSvIssuerEntities: [{ entityNo: "E1", name: "E", accepted: true, canAccept: false }],
    mChains: { items: [{ chainNo: "B2", name: "B" }], nextCursor: null }, mStoreOperatingContext: { revision: 7 },
    mSvFinancialBrandOriginal: { original: null }, mMallRefundPreview: { cashLimit: { currency: "CNY", minor: "100" } },
    mSvPlans: { ...empty, records: [plan] }, mSvPlan: plan, mSvSelectCustomer: customer, mScopeSelectCustomer: customer,
    mSvRechargeOptions: { issuerOptions: { legacyMode: true, issuers: [] }, plans: { ...empty, records: [plan] } },
    mSvResolveRecharge: { found: false, recharge: null }, mSvCancelCreate: { ...credited, status: "CANCELLED" }, mSvRecharge: credited,
    mGoodsList: { records: [], page: 1, size: 20, total: 0 }, mSvConsumptionResolve: { found: false }, mSvConsumptionOrder: service,
  };
  for (const name of Object.keys(m.api)) delete m.api[name];
  for (const [name, value] of Object.entries(reads)) m.api[name] = vi.fn(async () => structuredClone(value));
  for (const name of COMMANDS.flatMap((c) => c.sends)) m.api[name] ??= vi.fn();
  m.api.mSvBrandActivityContext = m.api.mSvActivityContext!;
  m.api.mSvBrandActivityPresets = m.api.mSvActivityPresets!;
});
afterEach(() => { wrapper?.unmount(); wrapper = undefined; vi.useRealTimers(); vi.restoreAllMocks(); });

async function open(c: Command): Promise<Vm> {
  wrapper?.unmount();
  m.hooks.load.length = 0; m.hooks.show.length = 0;
  c.setup?.();
  wrapper = mount(c.page, { ...(c.props ? { props: c.props } : {}), global: { mocks: { $t: (s: string) => s } } } as never);
  m.hooks.load.splice(0).forEach((f) => f(c.query ?? {}));
  m.hooks.show.splice(0).forEach((f) => f());
  await flushPromises();
  return wrapper.vm as unknown as Vm;
}
/** 命令按 `results` 依次应答；其余请求照旧，只多记一行 */
function record(c: Command, ...results: unknown[]) {
  c.sends.forEach((name, i) => {
    const plain = m.api[name]!.getMockImplementation();
    // 原地换实现：活动页在加载时就把接口函数取走了，换掉函数本身它看不见
    m.api[name]!.mockImplementation(async (...args: unknown[]) => {
      tape.push(`发 ${name} ${JSON.stringify(args)}`);
      if (i > 0) return plain?.(...args);
      const next = results.length > 1 ? results.shift() : results[0];
      if (next instanceof Error) throw next;
      return structuredClone(next);
    });
  });
}
/** 页面自己没接住的异常也录下来 */
async function settle(work: () => unknown) {
  try { await work(); } catch (e) { tape.push(`抛出 ${(e as Error).message}`); }
  await flushPromises();
}
const state = (vm: Vm, c: Command) => ({ 待确认: !!vm[c.pending], 落盘: [...disk.keys()] });

const ERRORS: [string, () => Error][] = [
  ["普通异常", () => new Error("timeout")],
  ["外来对象带 10409", () => Object.assign(new Error("x"), { code: 10409 })],
  ["QUOTE_EXPIRED", () => new Error("QUOTE_EXPIRED")],
  ...[-1, 401, 10400, 10403, 10404, 10409, 10410, 10500, 40040, 70006].map((code): [string, () => Error] => [String(code), () => new ApiError(code, "x")]),
];

describe.each(COMMANDS)("$name", (c) => {
  it("超时后原样重试，成功后清掉", async () => {
    const vm = await open(c);
    record(c, new ApiError(-1, "timeout"), c.ok);
    await settle(() => c.start(vm));
    tape.push("—— 重试");
    await settle(() => c.retry(vm));
    expect({ tape, ...state(vm, c) }).toMatchSnapshot();
  });

  it("超时后离开再进来，沿用设备上的记录", async () => {
    let vm = await open(c);
    record(c, new ApiError(-1, "timeout"), c.ok);
    await settle(() => c.start(vm));
    tape.length = 0;
    vm = await open(c);
    tape.push(`—— 已重进 ${JSON.stringify(state(vm, c))}`);
    if (vm[c.pending]) await settle(() => c.retry(vm));
    expect({ tape, ...state(vm, c) }).toMatchSnapshot();
  });

  it("每种错误之后记录还在不在", async () => {
    const seen: Record<string, string> = {};
    for (const [label, make] of ERRORS) {
      disk.clear();
      const vm = await open(c);
      record(c, make());
      await settle(() => c.start(vm));
      const s = state(vm, c);
      seen[label] = `${s.待确认 ? "待确认" : "可重新开始"}，${s.落盘.length ? "记录保留" : "记录已清"}`;
    }
    expect(seen).toMatchSnapshot();
  });

  it("设备存不进去时", async () => {
    const vm = await open(c);
    record(c, new ApiError(-1, "timeout"), c.ok);
    writeFails = true;
    await settle(() => c.start(vm));
    tape.push(`—— 再点一次 ${JSON.stringify(state(vm, c))}`);
    await settle(() => c.retry(vm));
    expect({ tape, ...state(vm, c) }).toMatchSnapshot();
  });

  // 商城售后存的是对象不是 JSON 文本，没有「截断」这回事
  it.skipIf(c.page === MallAfterSale)("设备上的记录坏了", async () => {
    const vm = await open(c);
    record(c, new ApiError(-1, "timeout"));
    await settle(() => c.start(vm));
    const keys = [...disk.keys()];
    const seen: Record<string, unknown> = {};
    for (const [label, raw] of [["截断", "{"], ["空对象", "{}"]] as const) {
      disk.clear();
      keys.forEach((k) => disk.set(k, raw));
      const again = await open(c);
      seen[label] = { ...state(again, c), 加载失败: again.failed ?? null };
    }
    expect(seen).toMatchSnapshot();
  });
});
