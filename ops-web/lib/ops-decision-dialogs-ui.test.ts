// @vitest-environment happy-dom
// 订单 / 售后 / 财务 / 评价 / 内容 / 风控：审批与资金动作都在自己的弹窗里。
// 每条都钉三件事：打开弹窗不提交、必填没填不能提交、确认后参数正确。
import { act, createElement as h, type ReactNode } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, describe, expect, it, vi, type Mock } from "vitest";

const state = vi.hoisted(() => ({ data: {} as Record<string, unknown>, fns: {} as Record<string, Mock> }));
vi.mock("@/lib/api", () => ({
  api: new Proxy({}, {
    get: (_t, k: string) => (state.fns[k] ??= vi.fn(async () => state.data[k] ?? { records: [], total: 0 })),
  }),
}));
vi.mock("@/lib/i18n", () => ({
  useI18n: () => ({ locale: "zh", t: (k: string) => k }),
  useT: () => (k: string) => k,
}));
vi.mock("@/lib/notify", () => ({ notify: { success: vi.fn(), error: vi.fn() } }));

import { ReconTab } from "@/app/orders/recon-tab";
import { ExceptionTab } from "@/app/orders/exception-tab";
import { ORDERS_COPY } from "@/app/orders/copy";
import { TicketsTab } from "@/app/after-sales/tickets-tab";
import { AFTER_SALES_COPY } from "@/app/after-sales/copy";
import { FINANCE_COPY } from "@/app/finance/copy";
import { RefundBackTab } from "@/app/finance/refund-back-tab";
import { InvoiceTab } from "@/app/finance/invoice-tab";
import { BuyerInvoiceTab } from "@/app/finance/buyer-invoice-tab";
import { PurchaseInvoiceTab } from "@/app/finance/purchase-invoice-tab";
import { PayoutAccountTab } from "@/app/finance/payout-account-tab";
import { PayablesTab } from "@/app/finance/payables-tab";
import { SettleBatchTab } from "@/app/finance/settle-batch-tab";
import { DebtTab } from "@/app/finance/debt-tab";
import { ReviewTab } from "@/app/reviews/review-tab";
import { AppealTab } from "@/app/reviews/appeal-tab";
import { REVIEWS_COPY } from "@/app/reviews/copy";
import { AuditTab } from "@/app/contents/audit-tab";
import { QuestionSection } from "@/app/contents/question-section";
import { CONTENTS_COPY } from "@/app/contents/copy";
import { EventTab } from "@/app/risk/event-tab";
import { BlacklistAddDialog } from "@/app/risk/blacklist-add-dialog";
import { BlacklistTab } from "@/app/risk/blacklist-tab";
import { RuleTab } from "@/app/risk/rule-tab";
import { RISK_COPY } from "@/app/risk/copy";
import { StorageTab } from "@/app/system/storage-tab";
import { SYSTEM_COPY } from "@/app/system/copy";

const o = ORDERS_COPY.zh, a = AFTER_SALES_COPY.zh, f = FINANCE_COPY.zh;
const r = REVIEWS_COPY.zh, m = CONTENTS_COPY.zh, k = RISK_COPY.zh;

let host: HTMLDivElement, root: Root, client: QueryClient;
beforeEach(() => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  state.data = {}; state.fns = {};
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
});
afterEach(async () => { await act(async () => root.unmount()); client.clear(); host.remove(); });

const tick = () => act(async () => { await new Promise((res) => setTimeout(res, 20)); });
async function render(node: ReactNode) {
  await act(async () => root.render(h(QueryClientProvider, { client }, node)));
  await tick();
}
const page = (row: unknown) => ({ records: [row], total: 1 });
const layers = () => [...document.querySelectorAll('[role="dialog"]')];
/** 最上面那层弹窗 */
const top = () => layers().at(-1)!;
const button = (scope: ParentNode, text: string) => {
  const hit = [...scope.querySelectorAll("button")].find((b) => b.textContent === text);
  if (!hit) throw new Error(`找不到按钮「${text}」`);
  return hit;
};
const click = async (el: HTMLElement) => { await act(async () => el.click()); await tick(); };
const rowClick = (text: string) => click(button(host.querySelector("tbody") ?? host, text));
/** 从行尾「更多」里点一项（Radix 菜单由 pointerdown 打开） */
async function menuClick(text: string) {
  const trigger = host.querySelector<HTMLElement>('tbody [aria-haspopup="menu"]')!;
  await act(async () => { trigger.dispatchEvent(new PointerEvent("pointerdown", { bubbles: true, button: 0 })); });
  await tick();
  const item = [...document.querySelectorAll<HTMLElement>('[role="menuitem"]')].find((x) => x.textContent === text);
  if (!item) throw new Error(`菜单里没有「${text}」`);
  await click(item);
}
async function type(el: HTMLInputElement | HTMLTextAreaElement, value: string) {
  const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  await act(async () => {
    Object.getOwnPropertyDescriptor(proto, "value")!.set!.call(el, value);
    el.dispatchEvent(new Event("input", { bubbles: true }));
  });
}
async function pick(el: HTMLSelectElement, value: string) {
  await act(async () => { el.value = value; el.dispatchEvent(new Event("change", { bubbles: true })); });
}
const field = (n = 0) => top().querySelectorAll<HTMLInputElement>("input, textarea")[n]!;
const calls = (name: string) => state.fns[name]?.mock.calls ?? [];

/** 弹窗已打开：先验没提交，填理由 / 编号，再点提交 */
async function submitWith(name: string, submit: string, value: string | null, args: unknown[]) {
  expect(calls(name)).toHaveLength(0);
  if (value !== null) {
    expect(button(top(), submit).disabled).toBe(true);
    await type(field(), "   ");
    expect(button(top(), submit).disabled).toBe(true);
    await type(field(), value);
  }
  await click(button(top(), submit));
  expect(calls(name)).toHaveLength(1);
  expect(calls(name)[0]!.slice(0, args.length)).toEqual(args);
}
/** 详情抽屉只读：里面不许有任何输入控件 */
const expectReadOnly = () => expect(top().querySelectorAll("input, textarea, select, [role=switch]")).toHaveLength(0);

describe("订单", () => {
  const diff = { diffNo: "D1", billDate: "2026-12-01", channel: "WECHAT", type: "CHANNEL_ONLY", channelTxnNo: "T1",
    orderNo: null, channelAmount: 100, platformAmount: 0, status: "PENDING", createdAt: "2026-12-01T00:00:00Z" };
  it("差异处理：掉单没选处理方式、没写说明都不能提交；填齐后参数正确", async () => {
    state.data.listReconDiffs = page(diff);
    await render(h(ReconTab, { c: o, canPay: true }));
    await rowClick(o.actionDetail); expectReadOnly();
    await click(button(top(), o.actionResolve));
    const box = top();
    expect(calls("resolveReconDiff")).toHaveLength(0);
    const submit = () => [...box.querySelectorAll("button")].at(-1)!;
    expect(submit().disabled).toBe(true);
    await type(box.querySelector("textarea")!, "已核对渠道流水");
    expect(submit().disabled).toBe(true);
    await pick(box.querySelector("select")!, "REFUND");
    await click(submit());
    expect(calls("resolveReconDiff")).toEqual([[{ diffNo: "D1", action: "REFUND", resolution: "已核对渠道流水" }]]);
  });
  it("忽略差异是要写说明的确认框", async () => {
    state.data.listReconDiffs = page(diff);
    await render(h(ReconTab, { c: o, canPay: true }));
    await menuClick(o.btnIgnore);
    await submitWith("ignoreReconDiff", o.btnIgnore, "渠道测试单", [{ diffNo: "D1", resolution: "渠道测试单" }]);
  });
  it("没有权限就没有处置入口", async () => {
    state.data.listReconDiffs = page(diff);
    await render(h(ReconTab, { c: o, canPay: false }));
    expect(host.querySelector('tbody [aria-haspopup="menu"]')).toBeNull();
    await rowClick(o.actionDetail);
    expect([...top().querySelectorAll("button")].some((b) => b.textContent === o.btnIgnore)).toBe(false);
  });
});

describe("售后", () => {
  const sale = { afterSaleNo: "AS1", documentNo: "SH-1", orderNo: "O1", merchantName: "甲店", buyerNickname: "乙", type: "REFUND_ONLY",
    refundMinor: 1200, reason: "少件", images: [], liability: null, verdict: null, status: "ARBITRATING", createdAt: "2026-12-01T00:00:00Z" };
  it("裁决：退款、责任、说明一次提交", async () => {
    state.data.listAfterSales = page(sale);
    await render(h(TicketsTab, { c: a, canHandle: true, intervene: true }));
    await rowClick(a.actionView); expectReadOnly();
    await click(button(top(), a.actionDecide));
    await submitWith("decideAfterSale", a.btnConfirmDecide, "商家漏发", [
      { afterSaleNo: "AS1", refund: true, liability: "MERCHANT", verdict: "商家漏发" }]);
  });
  it("没有处理权限看不到裁决", async () => {
    state.data.listAfterSales = page(sale);
    await render(h(TicketsTab, { c: a, canHandle: false }));
    expect(() => button(host, a.actionDecide)).toThrow();
  });
});

describe("财务", () => {
  it("退款分账要确认一次", async () => {
    state.data.listRefundSplitBacks = [{ afterSaleNo: "AS1", documentNo: "SH-1", orderNo: "O1", merchantName: "甲店", refundMinor: 1200 }];
    state.data.executeRefundSplitBack = { status: "REFUNDED" };
    await render(h(RefundBackTab, { c: f, canExecute: true }));
    await rowClick(f.btnExecuteBack);
    await submitWith("executeRefundSplitBack", f.confirmBackOk, null, ["AS1"]);
  });

  const invoice = { invoiceNo: "I1", documentNo: "KP-1", merchantName: "甲店", title: "甲公司", titleType: "COMPANY", taxNo: "91X",
    amount: 1000, settledAmount: 2000, status: "PENDING", createdAt: "2026-12-01T00:00:00Z" };
  it("开票与驳回是两个弹窗，页面主体不再放两份配置表单", async () => {
    state.data.listInvoiceRequests = page(invoice);
    await render(h(InvoiceTab, { c: f, canWrite: true }));
    expect(host.querySelector("#tax-threshold")).toBeNull();
    await rowClick(f.actionView); expectReadOnly();
    await click(button(top(), f.actionIssue));
    await submitWith("issueInvoice", f.btnIssueInvoice, " FP001 ", [{ invoiceNo: "I1", serialNo: "FP001" }]);
    await menuClick(f.btnRejectInvoice);
    await submitWith("rejectInvoice", f.btnRejectInvoice, "税号不符", [{ invoiceNo: "I1", reason: "税号不符" }]);
  });
  it("个税规则在自己的抽屉里保存，单位换算不变；只读时不能改", async () => {
    state.data.getTaxRule = { threshold: 80000, rate: 2000, updatedAt: "2026-12-01T00:00:00Z", updatedBy: "财务" };
    await render(h(InvoiceTab, { c: f, canWrite: true }));
    await click(button(host, f.taxTitle));
    expect(calls("saveTaxRule")).toHaveLength(0);
    await type(top().querySelector<HTMLInputElement>("#tax-rate")!, "15");
    await click(button(top(), "common.save"));
    expect(calls("saveTaxRule")[0]![0]).toEqual({ threshold: 80000, rate: 1500 });

    await render(h(InvoiceTab, { c: f, canWrite: false }));
    await click(button(host, f.taxTitle));
    expect(top().querySelector<HTMLInputElement>("#tax-rate")!.disabled).toBe(true);
    expect(() => button(top(), "common.save")).toThrow();
  });
  it("买家发票：登记号码 / 驳回原因分开填", async () => {
    state.data.listBuyerInvoiceRequests = [{ requestNo: "R1", orderNo: "O1", title: "乙公司", titleType: "COMPANY", amountMinor: 900, status: "PENDING", createdAt: 0 }];
    await render(h(BuyerInvoiceTab, { c: f, canIssue: true }));
    expect(host.querySelector("tbody input")).toBeNull();
    await rowClick(f.brMarkIssued);
    await submitWith("markBuyerInvoiceIssued", f.confirm, "FP9", ["R1", "FP9"]);
    await menuClick(f.brReject);
    await submitWith("rejectBuyerInvoiceRequest", f.brReject, "抬头有误", ["R1", "抬头有误"]);
  });
  it("进项票：抬头不符时没有核验入口，核验与驳回各自确认", async () => {
    const row = { invoiceNo: "P1", invoiceNumber: "NO1", titleName: "平台", amountMinor: 900, status: "SUBMITTED", titleMatched: true, settleNos: [], createdAt: 0 };
    state.data.listPurchaseInvoices = [row];
    await render(h(PurchaseInvoiceTab, { c: f, canVerify: true }));
    await rowClick(f.piVerify);
    await submitWith("verifyPurchaseInvoice", f.piVerify, null, ["P1"]);
    await menuClick(f.piReject);
    await submitWith("rejectPurchaseInvoice", f.piReject, "金额不符", ["P1", "金额不符"]);
    state.data.listPurchaseInvoices = [{ ...row, titleMatched: false }]; state.fns = {};
    await act(async () => { await client.invalidateQueries(); }); await tick();
    expect(() => button(host.querySelector("tbody")!, f.piVerify)).toThrow();
  });
  it("收款账户：通过要确认，驳回要写原因", async () => {
    state.data.listPayoutAccounts = page({ accountNo: "C1", entityNo: "E1", accountName: "甲", accountMasked: "****1", status: "PENDING", createdAt: 0 });
    await render(h(PayoutAccountTab, { c: f, canAudit: true }));
    await rowClick(f.paApprove);
    await submitWith("auditPayoutAccount", f.paApprove, null, ["C1", true]);
    state.fns.auditPayoutAccount!.mockClear();
    await menuClick(f.paReject);
    await submitWith("auditPayoutAccount", f.paReject, "户名不符", ["C1", false, "户名不符"]);
  });
  it("应付付款：没有流水号不能登记", async () => {
    state.data.listPayables = [{ settleNo: "S1", documentNo: "JS-1", merchantNo: "M1", netMinor: 500, grossMinor: 500, status: "PENDING_PAY", invoiceStatus: "VERIFIED", createdAt: 0 }];
    await render(h(PayablesTab, { c: f, canEdit: true, canPay: true }));
    expect(host.querySelector("tbody input")).toBeNull();
    await rowClick(f.pyPay);
    await submitWith("payPayable", f.pyPay, "BANK1", ["S1", "BANK1"]);
  });
  it("结算批次：放行写原因；付款单登记凭证与退回分开", async () => {
    state.data.listSettleBatches = [{ batchNo: "B1", documentNo: "PC-1", entityNo: "E1", netMinor: 500, status: "BLOCKED", payChannel: "WECHAT", settleCycle: "T7", periodFrom: 0, periodTo: 0, dueAt: 0, releasedAt: null, freezeExpireAt: null, billCount: 1, grossMinor: 500, blockReasons: [] }];
    state.data.listPayouts = [{ payoutNo: "PO1", batchNo: "B2", entityNo: "E1", amountMinor: 500, status: "EXPORTED", createdAt: 0 }];
    await render(h(SettleBatchTab, { c: f, canExecute: true, canPayout: true }));
    expect(host.querySelector("input")).toBeNull();
    await click(button(host, f.sbRelease));
    await submitWith("approveSettleBatch", f.sbRelease, "已核实", ["B1", "已核实"]);
    await click(button(host, f.poPaidBtn));
    await submitWith("payPayout", f.poPaidBtn, "PZ1", ["PO1", "PZ1"]);
    const menus = host.querySelectorAll('[aria-haspopup="menu"]');
    expect(menus).toHaveLength(1);
    await menuClick(f.poFailBtn);
    await submitWith("failPayout", f.poFailBtn, "卡号错", ["PO1", "卡号错"]);
  });
  it("欠款抵扣：结果不明时只能原样重发同一笔，成功后下一笔换新键", async () => {
    state.data.merchantDebt = { entityNo: "E1", balanceMinor: 9900, txns: [] };
    await render(h(DebtTab, { c: f, canExecute: true }));
    await type(host.querySelector("input")!, "E1");
    await act(async () => { await new Promise((res) => setTimeout(res, 500)); });
    await tick();
    const attempt = async () => {
      await click(button(host, f.dbOffsetTitle));
      expect(button(top(), f.dbOffsetSubmit).disabled).toBe(true);
      await type(field(0), "19.99"); await type(field(1), "超期未还");
      await click(button(top(), f.dbOffsetSubmit));
    };
    state.fns.offsetDebtByDeposit = vi.fn().mockRejectedValueOnce(new Error("timeout")).mockResolvedValue({});
    await attempt();
    await click(button(top(), "confirm.cancel"));
    await click(button(host, "pending.resend"));
    expect(top().querySelector("input")).toBeNull();
    await click(button(top(), "pending.resend"));
    await attempt();
    const [first, second, third] = calls("offsetDebtByDeposit");
    expect(first!.slice(0, 3)).toEqual(["E1", 1999, "超期未还"]);
    expect(second).toEqual(first);
    expect(third![3]).not.toBe(first![3]);
  });
  it("欠款查询失败：报错，不画成 0 元", async () => {
    state.fns.merchantDebt = vi.fn().mockRejectedValue(new Error("库连不上"));
    await render(h(DebtTab, { c: f, canExecute: true }));
    await type(host.querySelector("input")!, "E1");
    await act(async () => { await new Promise((res) => setTimeout(res, 500)); });
    await tick();
    expect(host.textContent).toContain("库连不上");
    expect(host.textContent).not.toContain(f.dbBalance);
  });
});

describe("评价", () => {
  const review = { reviewNo: "RV1", merchantName: "甲店", score: 1, scoreProduct: 1, scoreFulfill: 1, scoreService: 1, content: "差",
    images: [], riskFlags: [], status: "PENDING", createdAt: "2026-12-01T00:00:00Z" };
  it("通过不用理由，下架必须写", async () => {
    state.data.listReviews = page(review); state.data.decideReview = review;
    await render(h(ReviewTab, { c: r, canAudit: true }));
    await rowClick(r.actionView); expectReadOnly();
    await click(button(top(), r.btnPass));
    await submitWith("decideReview", r.btnPass, null, ["RV1", true]);
    state.fns.decideReview!.mockClear();
    await menuClick(r.btnTakeDown);
    await submitWith("decideReview", r.btnTakeDown, "辱骂", ["RV1", false, "辱骂"]);
  });
  it("申诉成立与维持原评价方向不能反", async () => {
    const appeal = { appealNo: "AP1", reviewNo: "RV1", merchantName: "甲店", reason: "恶意", status: "PENDING", createdAt: "2026-12-01T00:00:00Z", review };
    state.data.listReviewAppeals = page(appeal); state.data.decideAppeal = appeal;
    await render(h(AppealTab, { c: r, canAudit: true }));
    await rowClick(r.btnKeepReview);
    await submitWith("decideAppeal", r.btnKeepReview, "证据不足", ["AP1", false, "证据不足"]);
    state.fns.decideAppeal!.mockClear();
    await menuClick(r.actionUphold);
    await submitWith("decideAppeal", r.actionUphold, "属实", ["AP1", true, "属实"]);
  });
});

describe("内容", () => {
  const post = { postNo: "P1", title: "笔记", content: "正文", authorName: "丙", authorType: "USER", communityNo: "", communityName: "", riskHits: [], likeCount: 0, status: "PENDING", createdAt: "2026-12-01T00:00:00Z" };
  it("通过与驳回各自一个弹窗，驳回必须写原因", async () => {
    state.data.listPosts = page(post);
    await render(h(AuditTab, { c: m, canAudit: true }));
    await rowClick(m.actionView); expectReadOnly();
    await click(button(top(), m.actionPass));
    await submitWith("decidePost", m.actionPass, null, [{ postNo: "P1", to: "PASSED", remark: "" }]);
    state.fns.decidePost!.mockClear();
    await menuClick(m.actionReject);
    await submitWith("decidePost", m.actionReject, "有广告", [{ postNo: "P1", to: "REJECTED", remark: "有广告" }]);
  });
  it("回答与隐藏提问分开", async () => {
    state.data.listQuestions = page({ questionNo: "Q1", skuTitle: "米", content: "几斤", status: "PENDING", createdAt: "2026-12-01T00:00:00Z" });
    await render(h(QuestionSection, { c: m, canEdit: true }));
    await rowClick(m.actionAnswer);
    await submitWith("answerQuestion", m.btnAnswer, "五斤", [{ questionNo: "Q1", answer: "五斤" }]);
    await menuClick(m.btnHide);
    await submitWith("hideQuestion", m.btnHide, "无关", [{ questionNo: "Q1", reason: "无关" }]);
  });
});

describe("风控", () => {
  it("拉黑：默认到期日从今天起算，过去的时间不能提交，发出去的是 ISO", async () => {
    await render(h(BlacklistAddDialog, { c: k, onClose: () => {}, onDone: () => {} }));
    const until = top().querySelector<HTMLInputElement>("#bl-until")!;
    expect(Date.parse(until.value)).toBeGreaterThan(Date.now() + 80 * 86_400_000);
    await type(top().querySelector<HTMLInputElement>("#bl-subject")!, "U1");
    await type(top().querySelector<HTMLTextAreaElement>("#bl-reason")!, "刷单");
    const picked = until.value;
    await type(until, "2020-01-01T00:00");
    expect(button(top(), k.btnConfirmBlack).disabled).toBe(true);
    await type(until, picked);
    await click(button(top(), k.btnConfirmBlack));
    expect(calls("addBlacklist")).toEqual([[{ subjectType: "USER", subject: "U1", reason: "刷单", until: new Date(picked).toISOString() }]]);
  });
  it("确认风险与排除方向不能反，都要写依据", async () => {
    const event = { eventNo: "E1", type: "FAKE_ORDER", subjectType: "USER", subject: "U1", signals: ["同设备"], refs: [], status: "PENDING", createdAt: "2026-12-01T00:00:00Z" };
    state.data.listRiskEvents = page(event); state.data.decideRiskEvent = event;
    await render(h(EventTab, { c: k, canHandle: true }));
    await rowClick(k.btnDismiss);
    await submitWith("decideRiskEvent", k.btnDismiss, "家庭共用", ["E1", false, "家庭共用"]);
    state.fns.decideRiskEvent!.mockClear();
    await menuClick(k.btnConfirmRisk);
    await submitWith("decideRiskEvent", k.btnConfirmRisk, "同设备", ["E1", true, "同设备"]);
  });
  it("名单申诉成立 / 驳回", async () => {
    const entry = { blackNo: "BL1", subjectType: "USER", subject: "U1", reason: "刷单", until: "2027-01-01T00:00:00Z", active: true, appealStatus: "PENDING", appealReason: "误判", createdAt: "2026-12-01T00:00:00Z" };
    state.data.listBlacklists = page(entry); state.data.decideBlacklistAppeal = entry;
    await render(h(BlacklistTab, { c: k, canBlacklist: true }));
    await rowClick(k.actionAcceptAppeal);
    await submitWith("decideBlacklistAppeal", k.actionAcceptAppeal, "核实误判", ["BL1", true, "核实误判"]);
    state.fns.decideBlacklistAppeal!.mockClear();
    await menuClick(k.btnRejectAppeal);
    await submitWith("decideBlacklistAppeal", k.btnRejectAppeal, "证据充分", ["BL1", false, "证据充分"]);
  });
  it("规则开关不再随手提交，保存时阈值与开关一起交", async () => {
    state.data.listRiskRules = [{ type: "FAKE_ORDER", threshold: 80, autoBlock: false, updatedAt: "2026-12-01T00:00:00Z" }];
    await render(h(RuleTab, { c: k, canUpdate: true }));
    await rowClick(k.actionEdit);
    await click(top().querySelector<HTMLElement>("[role=switch]")!);
    expect(calls("saveRiskRule")).toHaveLength(0);
    await type(field(), "70");
    await click(button(top(), k.save));
    expect(calls("saveRiskRule")).toEqual([["FAKE_ORDER", 70, true]]);
  });
});

it("订单介入：去向与说明都填了才能提交", async () => {
  state.data.listExceptionOrders = page({ kind: "STUCK", stuckMinutes: 90, thresholdMinutes: 30,
    order: { orderNo: "O1", merchantName: "甲店", buyerNickname: "乙", status: "PAID", payAmount: 100, createdAt: "2026-12-01T00:00:00Z" } });
  state.data.listOrderInterventions = [];
  await render(h(ExceptionTab, { c: o, canModify: true }));
  await rowClick(o.actionDetail); expectReadOnly();
  await click(button(top(), o.actionIntervene));
  expect(calls("interveneOrder")).toHaveLength(0);
  await type(top().querySelector("textarea")!, "商家已发货");
  expect(button(top(), o.actionIntervene).disabled).toBe(true);
  const to = top().querySelector("select")!;
  const next = to.options[1]!.value;
  await pick(to, next);
  await click(button(top(), o.actionIntervene));
  expect(calls("interveneOrder")).toEqual([[{ orderNo: "O1", to: next, remark: "商家已发货" }]]);
});

describe("存储回收", () => {
  const c = SYSTEM_COPY.zh;
  const open = async (abnormal: boolean, batches: unknown[]) => {
    state.data = {
      getMediaOverview: { totalBytes: 0, totalCount: 3, activeBytes: 0, activeCount: 1, reclaimableBytes: 0, reclaimableCount: 2, abnormal },
      listMediaStoreUsage: [], listMediaBatches: batches, previewMediaPurge: { count: 7, bytes: 5 * 1024 * 1024, sample: [] },
      listMediaReclaimable: page({ assetKey: "a.png", storeNo: "S1", bytes: 1024, bizType: "GOODS", thumbUrl: "/a.png" }),
    };
    state.fns = {}; client.clear();
    await render(h(StorageTab, { key: `${abnormal}${batches.length}`, c, canPurge: true }));
    await click([...host.querySelectorAll<HTMLElement>('button, [role="tab"]')].find((x) => x.textContent?.includes(c.stViewReclaimable))!);
    await click(host.querySelector<HTMLElement>('tbody input[type="checkbox"], tbody [role="checkbox"]')!);
  };
  it("数据异常或有批次在跑时，勾选回收与全部回收都禁用", async () => {
    for (const [abnormal, batches] of [[true, []], [false, [{ batchNo: "B1", status: "RUNNING", purgedCount: 0, totalCount: 1 }]]] as const) {
      await open(abnormal, [...batches]);
      expect(button(host, c.stSelectAllFiltered).disabled).toBe(true);
      expect(button(host, c.stPurge).disabled).toBe(true);
    }
  });
  it("全部回收：先问张数与体积，照抄张数才提交", async () => {
    await open(false, []);
    await click(button(host, c.stSelectAllFiltered));
    expect(calls("purgeMedia")).toHaveLength(0);
    expect(top().textContent).toContain("7");
    expect(top().textContent).not.toMatch(/共 0(\.0+)? ?MB/);
    await type(field(), "7");
    await click([...top().querySelectorAll("button")].at(-1)!);
    expect(calls("purgeMedia")[0]![0]).toMatchObject({ expectedCount: 7 });
  });
});
