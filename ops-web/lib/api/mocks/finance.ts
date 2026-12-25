// 覆盖范围：分账结算（P-12.1）。本域的价值在**跨域收口**：
// 读商家的报备状态、消费售后的回退标记 —— 这两处不接上，前面几个域的字段就是死的。
import { bpToPercent, minorToMajor } from "@ai-shop/core/money";
import * as db from "@/lib/mock/db";
import { MAX_TAX_RATE } from "@/lib/constants";
import { MAX_SPLIT_RETRY, SETTLE_FREEZE_MIN_DAYS } from "@/lib/constants";
import { SETTLE_TRANSITIONS, type Settlement, type SettleStatRow, type PayoutList } from "@/lib/types";
import type { FinanceApi } from "../contracts/finance";
import type { Payout } from "@/lib/types";

/** 放款记录只活在内存里：mock 的批次放一次生成一条，刷新即清 —— 它不是演示数据的一部分 */
const mockPayouts: Payout[] = [];
import { pointsInspectionMock } from "./points-inspection";
import { pointsWorkbenchMock } from "./points-workbench";
import { pointsTreasuryMock } from "./points-treasury";
import { pointsEarningMock } from "./points-earning";
import { pointsConfigurationMock } from "./points-configuration";
import { fail, notFound } from "@/lib/biz-error";
import { wait } from "./_wait";

function find(settleNo: string): Settlement {
  const s = db.settlements.find((x) => x.settleNo === settleNo);
  if (!s) notFound("结算单", "Settlement", settleNo);
  return s;
}

/** 对账恒等式：gross = 佣金 + 服务费 + 实付。三个数来自三处，不校验必对不上。 */
function assertBalanced(s: Settlement) {
  const sum = s.commissionMinor + s.serviceFeeMinor + s.netMinor;
  if (sum !== s.grossMinor) {
    fail(`对账不平：基数 ${s.grossMinor} ≠ 佣金 ${s.commissionMinor} + 服务费 ${s.serviceFeeMinor} + 实付 ${s.netMinor}`, `Books do not balance: gross ${s.grossMinor} ≠ commission ${s.commissionMinor} + service fee ${s.serviceFeeMinor} + net ${s.netMinor}`);
  }
}

/** 取一张应付单，找不到就报错 —— mock 里也要报，否则开发期点到不存在的单是静默的 */
function mustBill(settleNo: string) {
  const b = db.settlements.find((x) => x.settleNo === settleNo);
  if (!b) fail("结算单不存在", "Settlement not found");
  return b;
}

export const financeMock: FinanceApi = {
  ...pointsEarningMock,
  pointsAdjustments: (q) => wait({ rows: [], next: q.after ?? 0, hasMore: false }),
  submitPointsAdjustment: () => fail("演示环境不支持积分调账", "Adjustment requires a connected backend"),
  reviewPointsAdjustment: () => fail("演示环境不支持积分调账", "Adjustment requires a connected backend"),
  orderPointsObligations: async () => wait({ known: false, activePolicies: -1, openBindings: -1, sourceSettled: false,
    pay: { known: false, openHolds: 0, pendingPromises: 0, openRefunds: 0, openStatements: 0, unknownFunds: 0, pendingEvents: 0 } }),
  orderPointsIntegration: async (q) => wait({ ...q, mode: "DETACHED", earnEnabled: false, redeemEnabled: false, version: -1, actor: null, reason: null, changedAt: 0 }),
  changeOrderPointsIntegration: async () => { fail("请连接隔离后端验证订单积分接线", "Verify order points integration with an isolated backend"); },
  inspectOrderPoints: async () => { fail("请连接隔离后端查询原订单积分状态", "Connect an isolated backend to inspect the original order points state"); },
  manualOrderPointsRefunds: async () => { fail("请连接隔离后端查询人工售后队列", "Connect an isolated backend to inspect the manual refund queue"); },
  closeOrderPointsRefund: async () => { fail("请连接隔离后端关闭人工售后", "Connect an isolated backend to close the manual refund"); },
  retryOrderPointsRefund: async () => { fail("请连接隔离后端重试人工售后", "Connect an isolated backend to retry the manual refund"); },
  ...pointsConfigurationMock,
  ...pointsTreasuryMock,
  ...pointsWorkbenchMock,
  ...pointsInspectionMock,
  pointsReceivables: async (q) => wait({ typeCode: q.typeCode, currency: "CNY", scale: 2, rows: [], next: q.after ?? 0, hasMore: false }),
  pointsOverview: async (market = "CN", typeCode) => {
    const types = await pointsConfigurationMock.pointsTypes();
    const type = typeCode ? types.find((t) => t.typeCode === typeCode) : types.find((t) => t.market === market && t.status === "ACTIVE");
    if (!type) fail("积分类型不存在", "Points type not found");
    const demo = type.typeCode === "POINTS_DEMO";
    return wait({ typeCode: type.typeCode, market: type.market, currency: type.currency, scale: type.scale,
      ratePoints: type.rate.pointsUnit, rateMinor: type.rate.minorUnit,
      uMinor: demo ? 12000 : 0, cMinor: demo ? 8000 : 0, dMinor: demo ? 3000 : 0, bMinor: demo ? 5000 : 0,
      reservedBMinor: demo ? 2000 : 0, lockedUMinor: demo ? 1000 : 0, lockedBMinor: demo ? 500 : 0, receivableMinor: demo ? 700 : 0 });
  },

  /*
   * **返回分页包，与真后端同形**。
   *
   * 此前 mock 返裸数组而后端返 `{records,…}` —— 页面按数组用，
   * 于是 mock 下一切正常、真接口下 `rows.filter is not a function` 整页崩。
   * mock 与真接口形状不一致时，mock 不再是「后端的替身」，而是一层遮罩。
   */
  // ── 自营应付账款 ──
  //
  // **mock 里各档都要有**：只造「待付款」的话，「票还没到所以付不了」
  // 那条分支永远看不见，而它恰恰是这一页最要紧的规则（票到付款）。
  listPayables: async (q = {}) =>
    wait(db.settlements.filter((s) =>
      s.businessMode === "SELF_OPERATED"
      && db.eqHit(q.status, s.status)
      && db.eqHit(q.entityNo, s.merchantNo))),

  /*
   * 收款账户（V358）。**三档都要有**：待审的能点审核，
   * 生效中的要能看出「已经有一张在用」，被驳回的要能看到原因 ——
   * 只造待审那一档的话，「通过之后旧卡会被顶替」这条规则在界面上看不见。
   */
  listPayoutAccounts: async (q = {}) => {
    const all = db.payoutAccounts.filter((a) =>
      db.eqHit(q.status, a.status) && db.eqHit(q.entityNo, a.entityNo));
    return wait({ records: all, total: all.length, page: q.page ?? 1, size: q.size ?? 20 });
  },

  auditPayoutAccount: async (accountNo, pass, remark) => {
    const a = db.payoutAccounts.find((x) => x.accountNo === accountNo);
    if (!a) fail("找不到这张收款账户", "Payout account not found");
    if (a.status !== "PENDING") fail("只有待审核的账户能审", "Only pending accounts can be audited");
    // 驳回必须写原因 —— 与后端同一套判据，否则按钮亮着、点了报错
    if (!pass && !remark?.trim()) fail("驳回必须写原因", "A reason is required to reject");
    if (pass) {
      // 通过时同主体的旧生效账户被顶替 —— 这条规则要能在 mock 里看出来
      db.payoutAccounts
        .filter((x) => x.entityNo === a.entityNo && x.status === "ACTIVE")
        .forEach((x) => { x.status = "DISABLED"; });
      a.status = "ACTIVE";
    } else {
      a.status = "REJECTED";
    }
    a.auditRemark = remark ?? null;
    a.auditedAt = Date.now();
    return wait({ ...a });
  },

  /*
   * 经营统计。**从 db.settlements 现算而不是写死一份** ——
   * 写死的话，mock 里的统计与 mock 里的结算单对不上，
   * 而「两个数对不上」正是这一页上线后最可能被报的问题，
   * 本地却永远复现不了。
   */
  listSettleStats: async (q) => {
    const key = (b: (typeof db.settlements)[number]) =>
      q.dim === "ENTITY" ? b.merchantNo
        : q.dim === "PAY_MERCHANT" ? (b.payMerchantNo ?? "__UNASSIGNED__")
          : (b.storeNo ?? "__UNASSIGNED__");
    const acc = new Map<string, SettleStatRow>();
    for (const b of db.settlements) {
      if (q.businessMode && b.businessMode !== q.businessMode) continue;
      const k = key(b) ?? "__UNASSIGNED__";
      const cur = acc.get(k) ?? { dimKey: k, dimName: k, grossMinor: 0, commissionMinor: 0,
        serviceFeeMinor: 0, channelFeeMinor: 0,
        freightIncomeMinor: 0, freightCostMinor: 0, netMinor: 0, billCount: 0 };
      cur.grossMinor += b.grossMinor ?? 0;
      cur.commissionMinor += b.commissionMinor ?? 0;
      cur.serviceFeeMinor += b.serviceFeeMinor ?? 0;
      // 渠道费这一列 **mock 算不出来**：后端的 SettleBillVO 本来就没有暴露它
      // （它在 StlBill 实体上有，但不进对外契约），所以这里恒 0。
      // 真后端的统计是直接从 stl_bill 聚合的，有这一列 —— 两边差异仅此一处。
      cur.channelFeeMinor += 0;
      // 运费两列与渠道费不同：**SettleBillVO 现在带了它们**（V367 / §9），
      // 所以 mock 能算出真数，不必留 0。留 0 的话这两列在 mock 下恒空，
      // 而它们恰好是这次要看的东西。
      cur.freightIncomeMinor += b.freightIncomeMinor ?? 0;
      cur.freightCostMinor += b.freightCostMinor ?? 0;
      cur.netMinor += b.netMinor ?? 0;
      cur.billCount += 1;
      acc.set(k, cur);
    }
    // 空门店那一行给个能读的名字 —— 与后端同一口径
    for (const r of acc.values()) {
      if (r.dimKey === "__UNASSIGNED__") r.dimName = q.dim === "STORE" ? "未分配门店" : "未分配";
    }
    return wait([...acc.values()].sort((a, b) => b.netMinor - a.netMinor));
  },

  /*
   * 付款清单。**三道闸都要能在 mock 里看见** ——
   * 只造可付的那批，界面上「blocked 区块」就永远是空的，
   * 而那一块恰恰是这一页最要紧的信息（财务要知道这一期少付了谁、为什么）。
   *
   * mock 的账号是假的明文，与真后端一样带在响应里 —— 端上的处理逻辑要一致：
   * 拿到即写进导出文件，不进任何 state。
   */
  payoutList: async (entityNo) => {
    const src = db.settlements.filter((b) =>
      b.businessMode === "SELF_OPERATED" && b.status !== "PAID"
      && db.eqHit(entityNo, b.merchantNo));
    const rows: PayoutList["rows"] = [];
    const blocked: PayoutList["blocked"] = [];
    const byEntity = new Map<string, typeof src>();
    for (const b of src) {
      byEntity.set(b.merchantNo, [...(byEntity.get(b.merchantNo) ?? []), b]);
    }
    for (const [ent, bills] of byEntity) {
      const sum = (xs: typeof bills) => xs.reduce((n, x) => n + (x.netMinor ?? 0), 0);
      const notConfirmed = bills.filter((b) => b.status !== "CONFIRMED");
      if (notConfirmed.length) {
        blocked.push({ entityNo: ent, merchantName: ent, amountMinor: sum(notConfirmed),
          billCount: notConfirmed.length, reason: "还没确认对账" });
      }
      const confirmed = bills.filter((b) => b.status === "CONFIRMED");
      const noInv = confirmed.filter((b) => b.invoiceStatus !== "VERIFIED" && b.invoiceStatus !== "NO_INVOICE");
      if (noInv.length) {
        blocked.push({ entityNo: ent, merchantName: ent, amountMinor: sum(noInv),
          billCount: noInv.length, reason: "进项票还没核验，也没标无票供应商" });
      }
      const payable = confirmed.filter((b) => b.invoiceStatus === "VERIFIED" || b.invoiceStatus === "NO_INVOICE");
      if (!payable.length) continue;
      const acc = db.payoutAccounts.find((a) => a.entityNo === ent && a.status === "ACTIVE");
      if (!acc) {
        blocked.push({ entityNo: ent, merchantName: ent, amountMinor: sum(payable),
          billCount: payable.length, reason: "没有生效中的收款账户，钱不知道打给谁" });
        continue;
      }
      rows.push({
        entityNo: ent, merchantName: acc.accountName, accountType: acc.accountType,
        accountName: acc.accountName, accountNumber: "6222020000" + ent.slice(-6).padStart(9, "0"),
        bankName: acc.bankName ?? null, bankBranch: acc.bankBranch ?? null,
        amountMinor: sum(payable), billCount: payable.length,
        remark: "货款-" + ent, settleNos: payable.map((b) => b.settleNo),
      });
    }
    return wait({ rows, blocked, totalMinor: rows.reduce((n, r) => n + r.amountMinor, 0) });
  },

  /*
   * 银行流水导入。**mock 也要真的解析**：只回一个「成功 N 条」的假数字，
   * 页面上那三类结果（入库 / 跳过 / 失败明细）就永远只看得到一类，
   * 而它们恰恰对应三种完全不同的处置。
   *
   * ⚠️ 已导入的流水号存在模块级集合里，**刷新页面就忘了** —— 真后端靠唯一键，
   * 不会忘。所以「重复上传被跳过」这件事在 mock 里只在一次会话内成立。
   */
  importBankFlows: async (fileName, csv) => {
    const lines = (csv ?? "").replace(/\r\n?/g, "\n").split("\n");
    const head = lines.findIndex((l) => l.includes("流水号") && (l.includes("金额") || l.includes("发生额")));
    if (head < 0) {
      return wait({ total: 1, imported: 0, skipped: 0, failed: 1,
        failures: [{ line: 0, reason: "找不到表头：至少要有「流水号」和「金额」两列" }] }, 300);
    }
    const cols = lines[head].split(",").map((x) => x.replace(/\s/g, ""));
    const at = (names: string[]) => cols.findIndex((c) => names.some((n) => c.includes(n)));
    const iNo = at(["流水号", "凭证号"]);
    const iAmt = at(["金额", "发生额"]);
    const iDir = at(["借贷", "方向", "收支"]);
    let imported = 0;
    let skipped = 0;
    const failures: { line: number; reason: string }[] = [];
    for (let i = head + 1; i < lines.length; i++) {
      const raw = lines[i];
      if (!raw.trim()) continue;
      const cells = raw.split(",");
      const no = (cells[iNo] ?? "").trim();
      if (!no) continue;   // 页脚合计行
      const amt = (cells[iAmt] ?? "").replace(/[,¥￥\s]/g, "");
      if (!amt || Number.isNaN(Number(amt))) {
        failures.push({ line: i + 1, reason: `看不懂的金额：${cells[iAmt] ?? ""}` });
        continue;
      }
      const dir = (cells[iDir] ?? "").trim();
      if (!dir && !amt.startsWith("-")) {
        failures.push({ line: i + 1, reason: "看不出收支方向：借贷标志列是空的，金额也没有负号" });
        continue;
      }
      if (importedFlowNos.has(no)) { skipped++; continue; }
      importedFlowNos.add(no);
      imported++;
    }
    return wait({ total: imported + skipped + failures.length, imported, skipped,
      failed: failures.length, failures }, 400);
  },

  confirmPayable: async (settleNo) => {
    const b = mustBill(settleNo);
    // 未对账不能付款 —— 付了一个双方还没认的数
    if (b.status !== "PENDING_RECON") fail("只有待对账的单能确认", "Only bills awaiting reconciliation can be confirmed");
    b.status = "CONFIRMED";
    return wait({ ...b });
  },

  payPayable: async (settleNo, paymentRef) => {
    const b = mustBill(settleNo);
    if (b.status !== "CONFIRMED") fail("只有已对账的单能登记付款", "Only reconciled bills can be marked paid");
    // 票到付款：要么票已核验，要么显式标过无票供应商
    if (b.invoiceStatus !== "VERIFIED" && b.invoiceStatus !== "NO_INVOICE") {
      fail("票还没到 —— 核验进项票，或先标记为无票供应商",
        "Invoice not received — verify it, or mark the supplier as invoice-exempt");
    }
    b.status = "PAID";
    b.paymentRef = paymentRef;
    return wait({ ...b });
  },

  markNoInvoice: async (settleNo) => {
    const b = mustBill(settleNo);
    b.invoiceStatus = "NO_INVOICE";
    return wait({ ...b });
  },

  // ── 进项票 ──
  listPurchaseInvoices: async (q = {}) =>
    wait(db.purchaseInvoices.filter((i) => db.eqHit(q.status, i.status))),

  verifyPurchaseInvoice: async (invoiceNo) => {
    const i = db.purchaseInvoices.find((x) => x.invoiceNo === invoiceNo);
    if (!i) fail("发票不存在", "Invoice not found");
    // 抬头对不上不给过 —— 而界面上要说清是这个原因
    if (!i.titleMatched) fail("抬头与主体名不一致，不能核验", "Title does not match the entity name");
    i.status = "VERIFIED";
    return wait({ ...i });
  },

  rejectPurchaseInvoice: async (invoiceNo, reason) => {
    const i = db.purchaseInvoices.find((x) => x.invoiceNo === invoiceNo);
    if (!i) fail("发票不存在", "Invoice not found");
    i.status = "REJECTED";
    i.rejectReason = reason;
    return wait({ ...i });
  },

  // ── 买家开票申请 ──
  listBuyerInvoiceRequests: async (q = {}) =>
    wait(db.buyerInvoiceRequests.filter((r) => db.eqHit(q.status, r.status))),

  markBuyerInvoiceIssued: async (requestNo, invoiceNo) => {
    const r = db.buyerInvoiceRequests.find((x) => x.requestNo === requestNo);
    if (!r) fail("申请不存在", "Request not found");
    r.status = "ISSUED";
    r.invoiceNo = invoiceNo;
    r.issuedAt = Date.now();
    return wait({ ...r });
  },

  rejectBuyerInvoiceRequest: async (requestNo, reason) => {
    const r = db.buyerInvoiceRequests.find((x) => x.requestNo === requestNo);
    if (!r) fail("申请不存在", "Request not found");
    r.status = "REJECTED";
    r.rejectReason = reason;
    return wait({ ...r });
  },

  listSettlements: async (q = {}) =>
    wait(db.paginate(db.settlements, 1, 100, (s) =>
      db.eqHit(q.merchantNo, s.merchantNo)
      && db.eqHit(q.status, s.status)
      && db.eqHit(q.businessMode, s.businessMode ?? undefined))),

  // 失败的指令**也给**：出问题时要看的恰恰是它们
  listSplitRecords: async (q = {}) =>
    wait(db.paginate(db.splitRecords, 1, 100, (r) =>
      db.eqHit(q.settleNo, r.settleNo) && db.eqHit(q.action, r.splitAction))),

  // 队列直接由售后单派生，不另建实体：另建就有两份真相，且一定会不同步
  listRefundSplitBacks: async () => wait(db.afterSales.filter((a) => a.refundSplitPending)),

  executeRefundSplitBack: async (asNo) => {
    const a = db.afterSales.find((x) => x.afterSaleNo === asNo);
    if (!a) notFound("售后单", "After-sales case", asNo);
    if (!a.refundSplitPending) fail("该售后单没有待回退的分账", "This case has no split waiting to be reversed");
    // A manual retry cannot prove reversal or cash arrival, even in the operator preview.
    a.status = "REFUNDING";
    a.refundExecution = { executionNo: a.refundExecution?.executionNo ?? `RF-${asNo}`,
      status: "UNKNOWN", phase: "REVERSAL", errorCode: "REVERSE_UNCONFIRMED", resourceStatus: "PENDING" };
    return wait(a, 400);
  },

  listFeeRules: async () =>
    wait([...db.feeRules].sort((a, b) => b.effectiveFrom - a.effectiveFrom)),

  /**
   * 停用的版本要**参与覆盖再被移除**，不能直接跳过 —— 与后端同一套语义。
   * 「停用最新版本」的意图是回退到上一版；直接跳过会让最新版形同没存在过，
   * 于是命中的是更早的某一版：只调过一次时看不出区别，调过三次时结果完全不同。
   */
  effectiveFeeRates: async (at = Date.now()) => {
    const out: Record<string, number> = {};
    for (const r of [...db.feeRules].filter((r) => r.effectiveFrom <= at)
      .sort((a, b) => a.effectiveFrom - b.effectiveFrom)) {
      const key = `${r.businessMode}|${r.trafficSource}`;
      if (r.enabled !== 1) delete out[key];
      else out[key] = r.rateBp;
    }
    return wait(out);
  },

  addFeeRule: async (v) => {
    // 少一个零和多一个零是同一次手滑：5000（50%）打成 50000 就是 500%，
    // 净额会变成大额负数并一路走到分账
    if (v.rateBp < 0 || v.rateBp > 10_000) {
      fail("费率必须在 0–10000 万分比之间", "The rate must be between 0 and 10000 basis points");
    }
    const rule = {
      ruleNo: `FR-${db.feeRules.length + 1}`,
      businessMode: v.businessMode,
      trafficSource: v.trafficSource,
      rateBp: v.rateBp,
      effectiveFrom: v.effectiveFrom ?? Date.now(),
      enabled: 1,
      remark: v.remark ?? null,
    };
    db.feeRules.push(rule);
    return wait(rule, 400);
  },

  listInvoiceRequests: (q = {}) =>
    wait(
      db.paginate(db.invoiceRequests, q.page, q.size, (i) =>
        db.eqHit(q.status, i.status) && db.kwHit(q.keyword, i.invoiceNo, i.merchantName, i.title),
      ),
    ),

  issueInvoice: async ({ invoiceNo, serialNo }) => {
    const iv = db.invoiceRequests.find((x) => x.invoiceNo === invoiceNo);
    if (!iv) notFound("开票申请", "Invoice request", invoiceNo);
    // 重复开票就是重复虚开
    if (iv.status !== "PENDING") fail(`该申请已${iv.status === "ISSUED" ? "开票" : "驳回"}，不能重复处理`, `This request was already ${iv.status === "ISSUED" ? "issued" : "rejected"} and cannot be handled twice`);
    if (!serialNo.trim()) fail("发票流水号不能为空", "The invoice serial number cannot be empty");
    if (iv.titleType === "COMPANY" && !iv.taxNo?.trim()) {
      fail("企业抬头必须有纳税人识别号，请让商家补填后再开", "A company title needs a tax ID — ask the merchant to supply it before issuing");
    }
    // 超出已结算金额的部分没有真实交易对应，就是虚开
    if (iv.amount > iv.settledAmount) {
      fail(`开票金额超过该周期已结算金额（${minorToMajor(iv.settledAmount)} 元）`, `The invoice exceeds what was settled this period (¥${minorToMajor(iv.settledAmount)})`);
    }

    iv.status = "ISSUED";
    iv.serialNo = serialNo.trim();
    iv.decidedAt = new Date().toISOString();
    return wait(iv, 400);
  },

  rejectInvoice: async ({ invoiceNo, reason }) => {
    const iv = db.invoiceRequests.find((x) => x.invoiceNo === invoiceNo);
    if (!iv) notFound("开票申请", "Invoice request", invoiceNo);
    if (iv.status !== "PENDING") fail("该申请已处理，不能重复处理", "This request has already been handled");
    if (!reason.trim()) fail("驳回开票必须写原因", "Rejecting an invoice request needs a reason");
    iv.status = "REJECTED";
    iv.remark = reason.trim();
    iv.decidedAt = new Date().toISOString();
    return wait(iv, 400);
  },

  getInvoiceTitle: async () => wait(db.invoiceTitle),

  saveInvoiceTitle: async (v) => {
    // **与后端同一条规则**：缺这两项供应商根本开不出票，存下去只会让人以为已经配好了。
    // mock 放宽的话，开发时看着能存、接真后端才被 10400 拒 —— 那正是这一族缺陷的来源。
    if (!v.companyName?.trim()) fail("公司全称必填", "The company name is required");
    if (!v.taxNo?.trim()) fail("纳税人识别号必填", "The tax number is required");
    Object.assign(db.invoiceTitle, v);
    return wait(db.invoiceTitle, 400);
  },

  getTaxRule: async () => wait(db.taxRule),

  saveTaxRule: async (v) => {
    if (v.threshold < 0) fail("起征点不能为负", "The threshold cannot be negative");
    if (v.rate < 0) fail("税率不能为负", "The rate cannot be negative");
    if (v.rate > MAX_TAX_RATE) fail(`税率不得超过 ${bpToPercent(MAX_TAX_RATE)}%，超过一定是配置错误`, `The rate cannot exceed ${bpToPercent(MAX_TAX_RATE)}% — anything higher is a configuration error`);
    Object.assign(db.taxRule, v, { updatedAt: new Date().toISOString(), updatedBy: "admin" });
    return wait(db.taxRule, 400);
  },

  /*
   * 支付通道。**mock 里也要照后端的形状返回 `currentRate: null`** ——
   * 「没配过费率」是真实存在的初始状态，mock 里塞一个数会让页面
   * 永远走不到「未配置」那一支，而那正是运营第一次打开时看到的画面。
   */
  listPayChannels: async () => wait(db.payChannels.map(withCurrentRate)),

  // ── 账期批次
  listSettleBatches: async (q = {}) =>
    wait(db.settleBatches.filter((b) =>
      db.eqHit(q.status, b.status) && db.eqHit(q.entityNo, b.entityNo))),

  approveSettleBatch: async (batchNo, remark) => {
    const b = db.settleBatches.find((x) => x.batchNo === batchNo);
    if (!b) notFound("批次", "Batch", batchNo);
    /*
     * mock 也走「必须写原因」这条规则：恒成功的 mock 会让端上
     * 「不写原因就点不动」那段界面永远走不到 —— 而那正是这个动作最要紧的约束。
     */
    if (!remark || !remark.trim()) fail("放行必须写原因", "A reason is required");
    // 只有挂起中的能人工处置：已放行的再挂起最危险 —— 钱已经在路上，界面却显示挂起
    if (b.status !== "BLOCKED" && b.status !== "RECONCILING") {
      fail(`只有挂起中的批次能人工处置，当前 ${b.status}`,
        `Only blocked batches can be decided, now ${b.status}`);
    }
    b.status = "RECONCILED";
    b.decidedBy = "admin";
    b.decideRemark = remark;
    return wait({ ...b });
  },

  /**
   * 放款（V391）。mock 也走三道闸里最常撞的那道：**只有 RECONCILED 能放**。
   * 一批一笔（mock 的批次没有多收款号），户名从收款账户快照。
   */
  releaseSettleBatch: async (batchNo) => {
    const b = db.settleBatches.find((x) => x.batchNo === batchNo);
    if (!b) notFound("批次", "Batch", batchNo);
    if (b.status !== "RECONCILED") {
      fail(`批次当前状态 ${b.status} 不能放款，只有自查通过的批次能放`,
        `Batch is ${b.status}; only RECONCILED batches can be released`);
    }
    /*
     * mock 库里批次用 M0001 这种商家号、收款账户用 E2026… 这种主体号，两套编号对不上
     * （历史原因，别处也没统一）。按号找不到就回落到任一生效账户 —— 这里要演示的是放款链路，
     * 不是「没账户怎么办」；那条闸真后端有 PayoutFlowTest 钉着。
     */
    const acc = db.payoutAccounts.find((a) => a.entityNo === b.entityNo && a.status === "ACTIVE")
      ?? db.payoutAccounts.find((a) => a.status === "ACTIVE");
    if (!acc) fail(`主体 ${b.entityNo} 没有生效中的收款账户`, `Entity ${b.entityNo} has no active payout account`);
    const p = {
      payoutNo: `PO${Date.now()}`, batchNo, entityNo: b.entityNo, payMerchantNo: null,
      accountName: acc.accountName, bankName: acc.bankName ?? null, bankBranch: acc.bankBranch ?? null,
      accountNoMasked: acc.accountMasked, amountMinor: b.netMinor, billCount: b.billCount,
      currency: "CNY", status: "PENDING" as const, channel: "MANUAL" as const,
      paymentRef: null, bankFlowNo: null, exportedAt: null, paidAt: null, paidBy: null,
      matchedAt: null, failReason: null, settleNos: [] as string[],
    };
    mockPayouts.push(p);
    b.status = "RELEASED";
    b.releasedAt = Date.now();
    return wait([{ ...p }]);
  },

  listPayouts: async (q = {}) =>
    wait(mockPayouts.filter((p) => db.eqHit(q.status, p.status) && db.eqHit(q.entityNo, p.entityNo))),

  payPayout: async (payoutNo, paymentRef) => {
    const p = mockPayouts.find((x) => x.payoutNo === payoutNo);
    if (!p) notFound("放款", "Payout", payoutNo);
    if (!paymentRef || !paymentRef.trim()) fail("凭证号必填", "Payment reference is required");
    if (p.status !== "PENDING" && p.status !== "EXPORTED") {
      fail(`放款记录当前状态 ${p.status}，不能登记付款`, `Payout is ${p.status}; cannot mark paid`);
    }
    p.status = "PAID";
    p.paymentRef = paymentRef.trim();
    p.paidAt = Date.now();
    p.paidBy = "admin";
    return wait({ ...p });
  },

  failPayout: async (payoutNo, reason) => {
    const p = mockPayouts.find((x) => x.payoutNo === payoutNo);
    if (!p) notFound("放款", "Payout", payoutNo);
    if (!reason || !reason.trim()) fail("退回必须写原因", "A reason is required");
    p.status = "FAILED";
    p.failReason = reason.trim();
    const b = db.settleBatches.find((x) => x.batchNo === p.batchNo);
    if (b) { b.status = "RECONCILED"; b.releasedAt = null; }
    return wait({ ...p });
  },

  holdSettleBatch: async (batchNo, remark) => {
    const b = db.settleBatches.find((x) => x.batchNo === batchNo);
    if (!b) notFound("批次", "Batch", batchNo);
    if (!remark || !remark.trim()) fail("继续挂起必须写原因", "A reason is required");
    b.status = "BLOCKED";
    b.blockedReason = remark;
    b.blockedAt = Date.now();
    b.decidedBy = "admin";
    b.decideRemark = remark;
    return wait({ ...b });
  },

  // ── 商家欠款
  merchantDebt: async (entityNo) =>
    wait(db.merchantDebts[entityNo]
      ?? { entityNo, balanceMinor: 0, txns: [] }),

  offsetDebtByDeposit: async (entityNo, amountMinor, reason, _requestNo) => {
    const d = db.merchantDebts[entityNo];
    if (!d || d.balanceMinor <= 0) fail("这家没有待抵扣的欠款", "No outstanding debt");
    // 两头封顶，与后端一致：不超过欠款，也不超过保证金可用额（mock 里假设可用 5000）
    const available = 5_000;
    const take = Math.min(d.balanceMinor, amountMinor, available);
    if (take <= 0) fail("保证金可用额不足", "Deposit balance is insufficient");
    d.balanceMinor -= take;
    d.txns.unshift({
      txnNo: `DBT-MOCK-${d.txns.length + 1}`, txnType: "DEPOSIT",
      amountMinor: -take, balanceAfterMinor: d.balanceMinor,
      sourceType: null, sourceNo: null, batchNo: null,
      reason: `${reason || "保证金抵扣"}（操作人 admin）`, at: Date.now(),
    });
    return wait({ ...d });
  },

  updatePayChannel: async (channel, v) => {
    const row = db.payChannels.find((c) => c.payChannel === channel);
    if (!row) fail("通道不存在", "Channel not found");
    // 与后端 PayChannelMasterServiceImpl#updateSettings 一致：W2 起「无市场行 = 不可用」，空列表直接拒
    if (v.markets !== undefined) {
      const codes = v.markets.replace(/[[\]"\s]/g, "").split(",").filter(Boolean);
      if (!codes.length) fail("至少填一个市场；要停用请用开关", "Enter at least one market; use Disable to turn it off");
      v = { ...v, markets: JSON.stringify(codes) };
    }
    Object.assign(row, v);
    return wait(withCurrentRate(row), 300);
  },

  addPayChannelRate: async (channel, v) => {
    const row = db.payChannels.find((c) => c.payChannel === channel);
    if (!row) fail("通道不存在", "Channel not found");
    if (v.rateBp < 0 || v.rateBp > 10000) {
      fail("万分比越界 —— 把 0.38% 写成 38 是最常见的那种错",
        "Basis points out of range — writing 0.38% as 38 is the usual slip");
    }
    const rate = {
      rateNo: `PCR${Date.now()}${Math.floor(Math.random() * 1000)}`,
      payChannel: channel,
      payMethod: v.payMethod || "*",
      legalForm: v.legalForm || "*",
      rateBp: v.rateBp,
      minFeeMinor: v.minFeeMinor ?? 0,
      effectiveFrom: v.effectiveFrom ?? Date.now(),
      enabled: true,
      remark: v.remark ?? null,
    };
    row.rates = [rate, ...row.rates];
    return wait(rate, 300);
  },
};

/** 此刻生效的那一版：精确优先于通配，与后端 `PayChannelRateServiceImpl` 同一套。 */
function withCurrentRate(c: (typeof db.payChannels)[number]) {
  const now = Date.now();
  const usable = c.rates.filter((r) => r.enabled !== false && r.effectiveFrom <= now);
  const pick = (pm: string, lf: string) =>
    usable.filter((r) => r.payMethod === pm && r.legalForm === lf)
      .sort((a, b) => b.effectiveFrom - a.effectiveFrom)[0] ?? null;
  return { ...c, currentRate: pick("*", "*") };
}

/** mock 里已导入过的流水号。真后端靠 `uk_stl_bank_flow` 唯一键，这里只在一次会话内成立 */
const importedFlowNos = new Set<string>();
