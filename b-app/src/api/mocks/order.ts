// 交易：订单与配送、预约排期、自提点履约、售后 —— B 端替身的一域。
//
// 从 `api/mock.ts`（5240 行 / 228 个接口）按域拆出来；实现一个字没改。
// 合并在 `mocks/index.ts`，那里的类型标注保证**一个接口都不能少**。

import { assertTransition, db, delay, paginate, persist, pushMessage } from "@shared/mock/db";
import type { AppointmentSlot, PickingRow } from "@shared/types";
import { FULFILLMENT, SETTLE } from "@shared/utils/constants";
import {
  PICKUP_LIKE,
  belongsToMerchant,
  currentStoreNo,
  deliveryOverrides,
  findOrder,
  findOrderByAfterSale,
  myGoods,
  pickupView,
  pushTimeline,
  scopedToStore,
  storeOfOrder,
  takePendingAfterSale,
} from "./_shared";
import type { ExpressPickup, MerchantApi } from "../contract";
import { beginMockRefund } from "@shared/mock/refund";
import { EXPRESS_COMPANIES, expressCompaniesOf } from "@shared/utils/express-companies";

export const orderMock: Pick<MerchantApi,
  "mOrderList"
  | "mOrderWorklist"
  | "mOrderDetail"
  | "mOrderInventoryTrace"
  | "mFulfillmentOptions"
  | "mChangeFulfillment"
  | "mOrderTrace"
  | "mOrderUpdates"
  | "mShipPrecheck"
  | "mShip"
  | "mCorrectWaybill"
  | "mDelivered"
  | "mPrepare"
  | "mConfirmOfflinePay"
  | "mExpressCompanies"
  | "mExpressQuotes"
  | "mBookExpress"
  | "mExpressPickup"
  | "mCancelExpress"
  | "mAppointmentEntry"
  | "mAppointmentSlots"
  | "mOpenAppointmentSlot"
  | "mCloseAppointmentSlot"
  | "mDeliveryRule"
  | "mSaveDeliveryRule"
  | "mPickupOverview"
  | "mPickupOrders"
  | "mPickingList"
  | "mMarkArrived"
  | "mDeposit"
  | "mDepositTxns"
  | "mPendingInvoice"
  | "mStatement"
  | "mInvoiceTitle"
  | "mMyInvoices"
  | "mSubmitInvoice"
  | "mPayoutAccounts"
  | "mSubmitPayoutAccount"
  | "mAfterSaleList"
  | "mAfterSaleWorklist"
  | "mActiveAfterSaleForOrder"
  | "mAfterSaleDetail"
  | "mApproveAfterSale"
  | "mRejectAfterSale"
  | "mConfirmReturn"
  | "mConfirmRefund"
> = {
  // ---------------------------------------------------------------- 订单与配送
  async mOrderList(q) {
    const merchantNo = db.merchant.merchantNo;
    // 订单也按当前门店（后端 BizOrderController 五处判当前门店）
    let list = merchantNo
      ? scopedToStore(db.orders.filter((o) => belongsToMerchant(o, merchantNo))) : [];
    if (q.status) list = list.filter((o) => o.status === q.status);
    // 与 status 正交：商家的「待核销」= FULFILLING + 自提/到店核销类
    if (q.fulfillments?.length) {
      const want = new Set(q.fulfillments);
      list = list.filter((o) => want.has(o.fulfillment));
    }
    /*
     * 时间区间（P4）。**替身也要按同一条时间轴筛，也要拒绝非法日期** ——
     * 吞掉这两个参数的话，mock 下从报表点进来一路通畅且「看起来筛过了」，
     * 而真后端要么筛出另一批、要么直接报错。同本文件 mShip 那条注释的理由。
     *
     * `to` **含那一整天**：取 < 次日零点，与后端逐字一致。
     */
    const dayStart = (raw: string, name: string) => {
      const ms = Date.parse(`${raw}T00:00:00`);
      if (!/^\d{4}-\d{2}-\d{2}$/.test(raw) || Number.isNaN(ms)) {
        throw new Error(`${name} 要是 yyyy-MM-dd，收到的是「${raw}」`);
      }
      return ms;
    };
    if (q.from) {
      const from = dayStart(q.from, "from");
      list = list.filter((o) => o.createdAt >= from);
    }
    if (q.to) {
      const to = dayStart(q.to, "to") + 86400000;
      list = list.filter((o) => o.createdAt < to);
    }
    return delay(paginate(list, q.page, q.size));
  },

  async mOrderWorklist(q) {
    const merchantNo = db.merchant.merchantNo;
    const orders = merchantNo ? scopedToStore(db.orders.filter((o) => belongsToMerchant(o, merchantNo))) : [];
    const rows = orders.map((order) => {
      const as = order.afterSale;
      const afterSaleNo = as && ["APPLIED", "RETURNING", "WAIT_RECEIPT"].includes(as.status)
        ? as.afterSaleNo : null;
      const actionKind = afterSaleNo ? "AFTER_SALE" as const
        : order.status === "WAIT_OFFLINE_PAY" ? "RECEIVE_PAYMENT" as const
        : order.status === "PAID" ? "FULFILL" as const
        : order.status === "FULFILLING" && ["STORE_PICKUP", "NEIGHBOR_PICKUP"].includes(order.fulfillment)
          ? "VERIFY" as const : null;
      return actionKind ? { order, actionKind, priority: afterSaleNo ? 0 : actionKind === "RECEIVE_PAYMENT" ? 1
        : actionKind === "FULFILL" ? 2 : 3, afterSaleNo, afterSaleStatus: afterSaleNo ? as!.status : null } : null;
    }).filter((row) => row !== null).sort((a, b) => a.priority - b.priority || a.order.createdAt - b.order.createdAt
      || a.order.orderNo.localeCompare(b.order.orderNo));
    return delay(paginate(rows, q.page, q.size));
  },

  async mOrderDetail(orderNo) {
    return delay({ ...findOrder(orderNo) });
  },

  async mOrderInventoryTrace(orderNo) {
    const order = findOrder(orderNo);
    return delay({ orderNo: order.payOrderNo || order.orderNo, reservations: [], syncEvents: [] });
  },

  async mFulfillmentOptions(orderNo) {
    const order = findOrder(orderNo);
    const currentFulfillment = order.fulfillment;
    const eligible = order.status === "PAID" && !order.expressNo && !order.afterSale;
    return delay({ subOrderNo: orderNo, currentFulfillment, version: 0,
      options: ["MERCHANT_DELIVERY", "EXPRESS"].map((fulfillment) => ({
        fulfillment, allowed: fulfillment === currentFulfillment || eligible,
        reason: fulfillment === currentFulfillment || eligible ? null : "此订单当前不可切换配送方式",
      })) });
  },
  async mChangeFulfillment(orderNo, req) {
    const order = findOrder(orderNo);
    if (req.expectedVersion !== 0 || !req.reason.trim() || order.status !== "PAID"
      || order.expressNo || order.afterSale) throw new Error("此订单当前不可切换配送方式");
    order.fulfillment = req.targetFulfillment as typeof order.fulfillment;
    persist();
    return delay({ order: { ...order }, version: 1 });
  },

  async mOrderTrace(orderNo) {
    // 与真后端同口径：不是快递 / 还没回填单号 → null；B 端没有微信插件，恒为自建轨迹
    const o = findOrder(orderNo);
    if (o.fulfillment !== "EXPRESS" || !o.expressNo || !o.trace) return delay(null);
    return delay({
      ...o.trace,
      displayMode: "self-map",
      displayToken: null,
      carrier: o.expressCompany ?? null,
      waybillNo: o.expressNo,
      refreshable: false,
    });
  },

  async mOrderUpdates(orderNo) {
    findOrder(orderNo);
    return delay([]);
  },

  async mShipPrecheck(orderNo, expressNo, expressCompany) {
    findOrder(orderNo);
    if (!EXPRESS_COMPANIES.some((c) => c.code === expressCompany) || !expressNo.trim()) {
      return delay({ verdict: "INVALID" as const, source: "LOCAL", status: null,
        checkedAt: Date.now(), reason: "快递公司或运单号无效", confirmationRequired: false });
    }
    return delay({ verdict: "UNKNOWN" as const, source: null, status: null,
      checkedAt: Date.now(), reason: "渠道尚无可核实的物流信息", confirmationRequired: false });
  },

  async mShip(orderNo, expressNo, expressCompany) {
    const o = findOrder(orderNo);
    /*
     * **替身也要校验快递公司。**吞掉这个参数的话，mock 下发货一路通畅，
     * 而真后端会 400 —— 「只在 mock 里验过」正是这个仓库反复吃过的那种绿。
     */
    if (!EXPRESS_COMPANIES.some((c) => c.code === expressCompany)) {
      throw new Error("请选择快递公司");
    }
    assertTransition(o.status, "FULFILLING");
    o.status = "FULFILLING";
    o.expressNo = expressNo;
    o.expressCompany = expressCompany;
    pushTimeline(o, "已发货");
    pushMessage(
      "TRADE",
      "你的订单已发货",
      `运单号 ${expressNo}，可在订单详情查看物流`,
      `/pages/order/index?orderNo=${o.orderNo}`,
    );
    persist();
    return delay(o);
  },

  async mCorrectWaybill(orderNo, expressNo, expressCompany, reason) {
    const o = findOrder(orderNo);
    if (o.status !== "FULFILLING" || o.fulfillment !== "EXPRESS" || !reason.trim()
        || !expressNo.trim() || !EXPRESS_COMPANIES.some((c) => c.code === expressCompany)) {
      throw new Error("运单信息不完整或订单不可更正");
    }
    o.expressNo = expressNo.trim();
    o.expressCompany = expressCompany;
    pushTimeline(o, "更正运单");
    persist();
    return delay(o);
  },

  async mDelivered(orderNo) {
    const o = findOrder(orderNo);
    /*
     * <b>只能操作当前门店的单</b> —— 与后端 `MerchantOrderServiceImpl.require()`
     * 同一条：「只按主体判的话，A 店店员能翻出 B 店的单」。
     * 替身不判的话，这条规则要等真机上第一次跨店点「已送达」才露面。
     */
    const cur = currentStoreNo();
    if (cur && storeOfOrder(o, db.stores) !== cur) {
      throw new Error("这一单不属于当前门店");
    }
    // 商家自送没有骑手轨迹，老板点一下就是送到了 —— 直接进完成态（ADR-005 §5）
    assertTransition(o.status, "COMPLETED");
    o.status = "COMPLETED";
    pushTimeline(o, "已送达");
    pushMessage(
      "TRADE",
      "订单已送达",
      "商家已标记送达，有问题可在订单里申请售后",
      `/pages/order/index?orderNo=${o.orderNo}`,
    );
    persist();
    return delay(o);
  },

  async mPrepare(orderNo) {
    const o = findOrder(orderNo);
    // 只在待发货时能备货；替身也判，否则「已发货再点」只在真机露面
    if (o.status !== "PAID") {
      throw new Error("当前状态不能备货");
    }
    // 幂等：已备货不覆盖，留住第一次的真实时间（同后端 prepare()）
    if (o.preparedAt == null) {
      o.preparedAt = Date.now();
      pushTimeline(o, "商家开始备货");
      persist();
    }
    return delay(o);
  },

  async mConfirmOfflinePay(subOrderNo) {
    const o = findOrder(subOrderNo);
    // 商家当面收到钱 → 与支付回调走到同一个状态。**平台不碰这笔钱**，
    // 所以这里没有任何「入账」动作，只有状态与留痕
    assertTransition(o.status, "PAID");
    o.status = "PAID";
    pushTimeline(o, "商家已确认收款");
    persist();
    return delay(o);
  },

  // ---------------------------------------------------------------- 本店可选快递公司

  // mock 只有大陆门店，且 mock 能叫快递（见下面 mBookExpress）：与真后端大陆门店、快递100 已开通时同形
  async mExpressCompanies() {
    return delay({
      market: "CN",
      courierPickupAvailable: true,
      companies: expressCompaniesOf("CN").map((c) => ({ ...c, traceSupported: true })),
    });
  },

  // ---------------------------------------------------------------- 快递代下单

  async mExpressQuotes(orderNo, weightKg) {
    requireExpressShippable(orderNo);
    assertWeight(weightKg);
    // 按重量估一个像样的价：首重 + 续重，各家差一点。**只按价升序给**，与真后端同一口径
    const extra = Math.max(0, Math.ceil(weightKg - 1));
    return delay(MOCK_CARRIERS
      .map((c, i) => {
        const price = 350 + i * 60 + extra * (120 + i * 20);
        return { carrier: c, carrierName: nameOf(c), priceMinor: price, listPriceMinor: Math.round(price * 2.2) };
      })
      .sort((a, b) => a.priceMinor - b.priceMinor));
  },

  async mBookExpress(orderNo, carrier, weightKg) {
    requireExpressShippable(orderNo);
    assertWeight(weightKg);
    // 替身也要校验快递公司（同 mShip 的理由）：吞掉参数的话 mock 一路通畅，真后端 400
    if (!MOCK_CARRIERS.includes(carrier)) throw new Error("请选择快递公司");
    const cur = pickups.get(orderNo);
    if (cur && OPEN.includes(cur.status)) throw new Error("这一单已经叫过快递，取消后才能重新叫");
    const p: ExpressPickup = {
      pickupNo: `EP${Date.now()}`,
      carrier,
      carrierName: nameOf(carrier),
      status: "CREATED",
      trackingNo: null,
      weightG: Math.round(weightKg * 1000),
      chargedWeightG: null,
      freightMinor: null,
      courierName: null,
      courierMobile: null,
      failReason: null,
      createdAt: Date.now(),
      sandbox: false,
      unconfirmed: false,
    };
    pickups.set(orderNo, p);
    return delay({ ...p });
  },

  async mExpressPickup(orderNo) {
    const p = pickups.get(orderNo);
    return delay(p ? { ...p } : null);
  },

  async mCancelExpress(orderNo) {
    const p = pickups.get(orderNo);
    if (!p || !OPEN.includes(p.status)) throw new Error("没有进行中的取件单");
    if (p.status === "PICKED") throw new Error("快递员已取件，不能再取消");
    p.status = "CANCELLED";
    p.failReason = "商家取消";
    return delay({ ...p });
  },

  // ---------------------------------------------------------------- 预约排期

  async mAppointmentEntry(storeNo) {
    return delay({
      hasAppointmentGoods: myGoods().some((g) => g.fulfillments.includes(FULFILLMENT.APPOINTMENT)),
      hasSlots: db.appointmentSlots.some((s) => s.storeNo === storeNo),
    });
  },

  async mAppointmentSlots(storeNo, from, to) {
    return delay(
      db.appointmentSlots
        .filter((s) => s.storeNo === storeNo && s.startAt >= from && s.startAt < to)
        .sort((a, b) => a.startAt - b.startAt)
        .map((s) => ({ ...s })),
    );
  },

  async mOpenAppointmentSlot(storeNo, slot) {
    const row: AppointmentSlot = {
      slotNo: `APS${Date.now()}`,
      storeNo,
      startAt: slot.startAt,
      endAt: slot.endAt,
      capacity: slot.capacity,
      booked: 0,
      remaining: slot.capacity,
      status: "OPEN",
    };
    db.appointmentSlots.push(row);
    persist();
    return delay({ ...row });
  },

  async mCloseAppointmentSlot(slotNo) {
    const row = db.appointmentSlots.find((s) => s.slotNo === slotNo);
    if (!row) throw new Error("时段不存在");
    // 停约**不删行也不赶人**：已经约进来的单还指着它，删掉的话取消时
    // 不知道该把名额还给谁，商家也查不到那天到底接了几单
    row.status = "CLOSED";
    persist();
    return delay({ ...row });
  },

  async mDeliveryRule() {
    // 配送规则是**这家店的**（后端 BizDashboardController#deliveryRule 读 currentStoreNo）
    const cur = currentStoreNo();
    return delay({ ...(cur ? deliveryOverrides.get(cur) ?? db.deliveryRule : db.deliveryRule) });
  },

  async mSaveDeliveryRule(rule) {
    const cur = currentStoreNo();
    if (cur) {
      // 改的是这家店的规则，别把另一家的也改了
      deliveryOverrides.set(cur, { ...rule });
      return delay({ ...rule });
    }
    db.deliveryRule = { ...rule };
    persist();
    return delay({ ...db.deliveryRule });
  },

  // ---------------------------------------------------------------- 自提点履约
  /**
   * 履约总览。三个数都从**同一份订单数据**算出来，不另存计数器 ——
   * 计数器与明细分开维护，迟早会出现「总览说 3 单、点进去只有 2 单」。
   */
  async mPickupOverview() {
    const pickupNo = db.merchant.pickupNo;
    const mine = db.orders.filter(
      (o) => o.fulfillment === "STORE_PICKUP" && (!pickupNo || o.pickupNo === pickupNo),
    );
    const startOfDay = new Date().setHours(0, 0, 0, 0);
    const itemCount = mine
      .filter((o) => o.status === "COMPLETED")
      .reduce((n, o) => n + o.items.reduce((k, it) => k + it.qty, 0), 0);
    return delay({
      pickupNo: pickupNo || "",
      pickupName: db.merchant.name || "",
      pendingVerify: mine.filter((o) => o.status === "FULFILLING"
        && PICKUP_LIKE.has(o.fulfillment)).length,
      // 「批次」= 今天标记过到货的单，按到货动作聚合
      arrivedBatches: mine.filter((o) => o.status !== "PAID" && o.createdAt >= startOfDay)
        .length,
      // 服务费按**已完成**的件数算：货还没交到人手上，这笔钱不该先算进来
      serviceFeeMinor: itemCount * SETTLE.fulfillFeePerItemMinor,
    });
  },

  /** 履约台的单：**按 PickupOrder 的形状发**（子单号 + 裁剪过的字段），与后端一致 */
  async mPickupOrders() {
    const pickupNo = db.merchant.pickupNo;
    return delay(
      db.orders
        .filter((o) => o.fulfillment === "STORE_PICKUP" && (!pickupNo || o.pickupNo === pickupNo))
        .map(pickupView),
    );
  },

  async mPickingList() {
    const pickupNo = db.merchant.pickupNo;
    const map = new Map<string, PickingRow>();
    for (const o of db.orders) {
      if (o.fulfillment !== "STORE_PICKUP") continue;
      if (pickupNo && o.pickupNo !== pickupNo) continue;
      if (!["PAID", "FULFILLING"].includes(o.status)) continue;
      const buyer = o.buyerNickname ?? db.user.nickname;
      for (const it of o.items) {
        const cur = map.get(it.skuNo) ?? {
          goodsNo: it.goodsNo,
          skuNo: it.skuNo,
          title: it.title,
          cover: it.cover,
          spec: it.spec,
          totalQty: 0,
          buyers: [],
        };
        cur.totalQty += it.qty;
        cur.buyers.push({ nickname: buyer, qty: it.qty, orderNo: o.orderNo });
        map.set(it.skuNo, cur);
      }
    }
    return delay([...map.values()].sort((a, b) => b.totalQty - a.totalQty));
  },

  async mMarkArrived(subOrderNos, _pickupNo) {
    const changed: ReturnType<typeof pickupView>[] = [];
    for (const no of subOrderNos) {
      // mock 的主单号当子单号用（一单一商家），与 pickupView 同一口径
      const o = db.orders.find((x) => x.orderNo === no);
      if (!o || o.status !== "PAID") continue;
      assertTransition(o.status, "FULFILLING");
      o.status = "FULFILLING";
      pushTimeline(o, "已到自提点，请及时取货");
      pushMessage(
        "TRADE",
        "到货了，记得来取",
        `取货码 ${o.verifyCode ?? ""}，到 ${o.pickupName ?? "自提点"} 报码即可`,
        `/pages/order/index?orderNo=${o.orderNo}`,
      );
      changed.push(pickupView(o));
    }
    persist();
    return delay(changed);
  },

  // ---------------------------------------------------------------- 售后

  /*
   * mock 给一个**不够**的状态：够的那一半没什么可看的，
   * 而「还差多少 + 限额因此被压着」正是这一页存在的理由。
   */
  async mDeposit() {
    return {
      paidMinor: 150_000,
      frozenMinor: 30_000,
      availableMinor: 120_000,
      requiredMinor: 200_000,
      sufficient: false,
      singleOrderLimitMinor: 50_000,
      dailyAmountLimitMinor: 500_000,
    };
  },

  async mDepositTxns() {
    // 五种流水类型各来一条 —— 少一种，那一种的文案就没人看过
    return [
      { txnNo: "DT-MOCK-5", txnType: "FREEZE", amountMinor: 30_000, balanceAfterMinor: 150_000,
        reason: "买家投诉理赔冻结", operator: "运营小李", createdAt: "2026-09-01 14:20" },
      { txnNo: "DT-MOCK-4", txnType: "DEDUCT", amountMinor: -20_000, balanceAfterMinor: 150_000,
        reason: "理赔扣划：订单 SO-8821", operator: "运营小李", createdAt: "2026-08-28 10:05" },
      // ⚠️ UNFREEZE 是**正数** —— 运营端对 FREEZE/UNFREEZE 都发正值，
      // 后端原样落库（Math.abs 只用在内部算冻结额那一步）。
      // 这里第一版写成负数，于是页面在 mock 下看着对、接真后端就反 ——
      // 替身与真实语义不一致，比没有替身更危险。
      { txnNo: "DT-MOCK-3", txnType: "UNFREEZE", amountMinor: 10_000, balanceAfterMinor: 170_000,
        reason: "争议撤销，解冻", operator: "运营小李", createdAt: "2026-08-20 16:40" },
      { txnNo: "DT-MOCK-2", txnType: "REFUND", amountMinor: -50_000, balanceAfterMinor: 170_000,
        reason: "降档退还", operator: "运营小王", createdAt: "2026-08-10 09:30" },
      { txnNo: "DT-MOCK-1", txnType: "PAY", amountMinor: 220_000, balanceAfterMinor: 220_000,
        reason: "入驻缴纳", operator: "运营小王", createdAt: "2026-07-01 11:00" },
    ];
  },

  /*
   * 待开票摘要。**跨两个月**是刻意的 —— 一张票覆盖全部待开票的单，
   * 不按月筛，而这件事只有跨月时才看得出来。
   */
  async mPendingInvoice() {
    return {
      payableMinor: 386_400,
      billCount: 3,
      periods: ["2026-07", "2026-08"],
      settleNos: ["ST-MOCK-1", "ST-MOCK-2", "ST-MOCK-3"],
    };
  },

  /*
   * 对账单。**三行是三种不同的状态**：已结算带凭证号、已分账未付款、待对账。
   * 只给「都结完了」那一种的话，「凭证号为空该显示什么」这件事就没人看过。
   */
  async mStatement(period?: string) {
    const lines = [
      /*
       * **三行的 net 都要满足 gross − 佣金 − 服务费 + 运费 − 快递费 = net**。
       * 这一页是凭证，商家会拿它逐笔勾对；mock 自己对不上账的话，
       * 页面看着正常而恒等式是错的 —— 那种错只有真商家拿计算器按一遍才会发现。
       *
       * 三种情形各一行：平台代寄扣掉、商家自寄不扣、非快递单（两列都 0）。
       */
      { settleNo: "ST-MOCK-1", orderNo: "SO-1001", subOrderNo: "SUB-1001",
        grossMinor: 200_000, commissionMinor: 10_000, serviceFeeMinor: 2_000,
        freightIncomeMinor: 800, freightCostMinor: 800,
        netMinor: 188_000, commissionRate: 500, status: "PAID", invoiceStatus: "VERIFIED",
        settledAt: 1_756_000_000_000, voucherNo: "BANK-20260820-001" },
      { settleNo: "ST-MOCK-2", orderNo: "SO-1002", subOrderNo: "SUB-1002",
        grossMinor: 150_000, commissionMinor: 7_500, serviceFeeMinor: 1_500,
        freightIncomeMinor: 800, freightCostMinor: 0,
        netMinor: 141_800, commissionRate: 500, status: "SPLIT", invoiceStatus: "PENDING",
        settledAt: null, voucherNo: null },
      { settleNo: "ST-MOCK-3", orderNo: "SO-1003", subOrderNo: "SUB-1003",
        grossMinor: 60_000, commissionMinor: 3_000, serviceFeeMinor: 600,
        freightIncomeMinor: 0, freightCostMinor: 0,
        netMinor: 56_400, commissionRate: 500, status: "PENDING_RECON", invoiceStatus: "PENDING",
        settledAt: null, voucherNo: null },
    ];
    return {
      period: period ?? "",
      businessMode: "SELF_OPERATED",
      grossMinor: 410_000, commissionMinor: 20_500, serviceFeeMinor: 4_100,
      // 合计也要对得上：1600 代收 − 800 实扣，net 比原来多 800
      freightIncomeMinor: 1_600, freightCostMinor: 800,
      netMinor: 386_200, billCount: 3,
      voucherNos: ["BANK-20260820-001"],
      lines,
    };
  },

  async mInvoiceTitle() {
    return {
      companyName: "邻高科技有限公司",
      taxNo: "91310000MA1K00000X",
      address: "上海市徐汇区某路 100 号",
      phone: "021-12345678",
      bankAccount: "招商银行上海分行 1234 5678 9012",
    };
  },

  async mMyInvoices() {
    // 三种状态各一条：驳回那条要能看到原因，否则他只会原样再传一次
    return [
      { invoiceNo: "PI-MOCK-3", period: "2026-08", invoiceNumber: "00123456",
        invoiceType: "GENERAL", titleName: "邻高科技有限公司", amountMinor: 386_400,
        status: "PENDING", rejectReason: null, settleNos: ["ST-MOCK-1"] },
      { invoiceNo: "PI-MOCK-2", period: "2026-07", invoiceNumber: "00123455",
        invoiceType: "SPECIAL", titleName: "邻高科技有限公司", amountMinor: 120_000,
        status: "REJECTED", rejectReason: "票面金额与应付合计不符，请核对后重开",
        settleNos: ["ST-MOCK-0"] },
      { invoiceNo: "PI-MOCK-1", period: "2026-06", invoiceNumber: "00123454",
        invoiceType: "GENERAL", titleName: "邻高科技有限公司", amountMinor: 98_000,
        status: "VERIFIED", rejectReason: null, settleNos: [] },
    ];
  },

  async mSubmitInvoice(v: { period: string; invoiceNumber: string; invoiceType: string;
    titleName: string; amountMinor: number }) {
    return {
      invoiceNo: "PI-MOCK-NEW", period: v.period, invoiceNumber: v.invoiceNumber,
      invoiceType: v.invoiceType, titleName: v.titleName, amountMinor: v.amountMinor,
      status: "PENDING", rejectReason: null, settleNos: ["ST-MOCK-1"],
    };
  },


  async mPayoutAccounts() {
    // 给「一张在用 + 一张被驳回」两种状态 —— 驳回原因要能在界面上看到，
    // 只给一张生效的卡就看不出驳回那条路长什么样
    return [
      { accountNo: "PAC-MOCK-2", entityNo: "E-MOCK", accountType: "CORPORATE" as const,
        accountName: "深圳市虹选科技有限公司", accountMasked: "****2577",
        bankName: "浦发银行", bankBranch: "深圳分行", status: "ACTIVE" as const,
        auditRemark: null, auditedAt: 1790000000000 },
      { accountNo: "PAC-MOCK-1", entityNo: "E-MOCK", accountType: "PERSONAL_BANK_CARD" as const,
        accountName: "武斌", accountMasked: "****8888",
        bankName: "招商银行", bankBranch: null, status: "REJECTED" as const,
        auditRemark: "户名与营业执照主体名不一致，请用对公账户", auditedAt: 1789000000000 },
    ];
  },

  async mSubmitPayoutAccount(v: { accountType: "PERSONAL_BANK_CARD" | "CORPORATE";
    accountName: string; accountNumber: string; bankName?: string; bankBranch?: string }) {
    // 掩码口径与后端一致（只留尾四位）—— mock 里也要一样，
    // 否则端上按 mock 调好的展示宽度到真接口就错位
    const tail = v.accountNumber.length <= 4 ? "****" : "****" + v.accountNumber.slice(-4);
    return { accountNo: "PAC-MOCK-NEW", entityNo: "E-MOCK", accountType: v.accountType,
      accountName: v.accountName, accountMasked: tail,
      bankName: v.bankName ?? null, bankBranch: v.bankBranch ?? null,
      status: "PENDING" as const, auditRemark: null, auditedAt: null };
  },

  async mAfterSaleList() {
    const merchantNo = db.merchant.merchantNo;
    /*
     * 返回**售后单**，不是订单。后端 /biz/after-sale 给的就是 List<AfterSaleVO>，
     * 而这里此前返回的是订单、且按 `o.status === "REFUNDING"` 筛 ——
     * 两个错误叠在一起：订单永远不会是这个状态（那是售后单的状态），
     * 于是商家端「售后」页签恒为空；就算筛出来了，形状也和后端对不上。
     */
    return delay(
      db.orders
        .filter((o) => o.afterSale && belongsToMerchant(o, merchantNo))
        .map((o) => o.afterSale!),
    );
  },

  async mAfterSaleWorklist(q) {
    const merchantNo = db.merchant.merchantNo;
    const pending = q?.pending ?? true;
    const page = q?.page ?? 1;
    const size = q?.size ?? 20;
    const rows = scopedToStore(db.orders.filter((o) => o.afterSale && belongsToMerchant(o, merchantNo)))
      .filter((o) => !pending || ["APPLIED", "WAIT_RECEIPT", "RETURNING"].includes(o.afterSale!.status))
      .sort((a, b) => (b.afterSale?.createdAt ?? 0) - (a.afterSale?.createdAt ?? 0))
      .map((o) => ({ afterSale: o.afterSale!, order: o }));
    return delay(paginate(rows, page, size));
  },
  async mActiveAfterSaleForOrder(orderNo) {
    const order = findOrder(orderNo);
    if (!belongsToMerchant(order, db.merchant.merchantNo) || !scopedToStore([order]).length) {
      throw new Error("订单不存在");
    }
    const as = order.afterSale;
    return delay(as && !["REFUNDED", "REJECTED", "CLOSED"].includes(as.status) ? as : null);
  },

  async mAfterSaleDetail(afterSaleNo) {
    const order = findOrderByAfterSale(afterSaleNo);
    if (!order || !belongsToMerchant(order, db.merchant.merchantNo)
      || !scopedToStore([order]).length || !order.afterSale) throw new Error("售后单不存在");
    return delay({ afterSale: order.afterSale, order });
  },

  async mApproveAfterSale(afterSaleNo, reply, refundMinor, refundMode) {
    const o = takePendingAfterSale(afterSaleNo);
    const as = o.afterSale!;
    if (refundMode && refundMode !== "CASH") throw new Error("一期仅支持现金退款");
    if (refundMinor != null && (refundMinor <= 0 || refundMinor !== as.refundMinor)) {
      throw new Error("一期仅支持子单整单全额退款");
    }
    as.merchantReply = reply;
    as.updatedAt = Date.now();
    // 核定金额 / 形式（AC9/AC10）：仅已签收能改金额，这里按后端一致存下
    if (refundMinor != null) as.approvedMinor = refundMinor;
    if (refundMode) as.refundMode = refundMode;

    /**
     * 同意后**按类型分流**，这是售后闭环此前缺的那半段：
     *   · 仅退款   → 直接退款
     *   · 退货退款 → 等用户寄回、商家确认收货**之后**才退款
     * 两者合成一条路的后果是「退款了货没回来」。
     */
    if (as.type === "RETURN_REFUND") {
      as.status = "WAIT_RETURN";
      pushTimeline(o, "商家已同意退货，等待寄回");
      pushMessage(
        "TRADE",
        "退货申请已通过",
        "请寄回商品并在订单里填写退货运单号",
        `/pages/order/index?orderNo=${o.orderNo}`,
      );
      persist();
      return delay(o.afterSale!);
    }

    // 仅退款 + 已揽收在途：不立即退，转「待收货后退款」（AC7）
    if (as.fulfillStage === "SHIPPED") {
      as.status = "WAIT_RECEIPT";
      as.waitReceipt = true;
      pushTimeline(o, "商家已同意，货在途——待商家确认退款");
      persist();
      return delay(o.afterSale!);
    }

    beginMockRefund(o);
    pushTimeline(o, "商家已同意，退款处理中");
    persist();
    return delay(o.afterSale!);
  },

  async mRejectAfterSale(afterSaleNo, reply) {
    const o = takePendingAfterSale(afterSaleNo);
    const as = o.afterSale!;
    if (!reply.trim()) throw new Error("驳回必须填写理由");
    as.merchantReply = reply;
    as.updatedAt = Date.now();
    // 驳回**不改订单状态** —— 用户还得能上升平台，直接置回已完成就把路堵死了
    as.status = "REJECTED";
    pushTimeline(o, `商家驳回：${reply}`);
    pushMessage(
      "TRADE",
      "售后被驳回",
      reply,
      `/pages/order/index?orderNo=${o.orderNo}`,
    );
    persist();
    return delay(o.afterSale!);
  },

  async mConfirmReturn(afterSaleNo, _request) {
    const o = findOrderByAfterSale(afterSaleNo);
    const as = o.afterSale!;
    if (as.type !== "RETURN_REFUND") throw new Error("该售后单不是退货退款");
    // 只认「已寄回」（后端 RETURNING）：用户还没寄就点确认收货，多半是误操作
    if (as.status !== "RETURNING") throw new Error("该售后已处理或状态不对");
    as.updatedAt = Date.now();
    pushTimeline(o, "商家已确认收到退货");
    // 确认收货与退款是同一个动作的两半，中间不留悬空态
    beginMockRefund(o);
    persist();
    return delay(o.afterSale!);
  },
  async mConfirmRefund(afterSaleNo, reason) {
    const o = findOrderByAfterSale(afterSaleNo);
    const as = o.afterSale!;
    if (as.status !== "WAIT_RECEIPT") throw new Error("该售后已处理或状态不对");
    if (o.status !== "COMPLETED" && !reason?.trim()) throw new Error("货物仍在途，请说明提前退款原因");
    as.updatedAt = Date.now();
    pushTimeline(o, "商家确认退款");
    beginMockRefund(o);
    persist();
    return delay(o.afterSale!);
  },
};

// ---- 快递代下单的替身状态。只在内存里：刷新即清空，够演示「报价 → 叫快递 → 取消」
const MOCK_CARRIERS = ["ZTO", "YTO", "YD", "STO", "JTSD", "JD", "DBL", "EMS"];
const OPEN: ExpressPickup["status"][] = ["CREATED", "ACCEPTED", "PICKED"];
const pickups = new Map<string, ExpressPickup>();

function nameOf(code: string): string {
  return EXPRESS_COMPANIES.find((c) => c.code === code)?.name ?? code;
}

/** 与真后端同一道闸：快递单、待发货（PAID）才能叫快递 */
function requireExpressShippable(orderNo: string) {
  const o = findOrder(orderNo);
  if (o.fulfillment !== "EXPRESS" || o.status !== "PAID") throw new Error("订单状态不允许该操作");
}

function assertWeight(kg: number) {
  if (!(kg >= 0.1 && kg <= 30)) throw new Error("重量要在 0.1 到 30 公斤之间");
}
