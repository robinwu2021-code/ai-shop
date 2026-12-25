// 门店订单三页的演示数据：一张付清后又到一笔重复款的单、一张部分退款的单、一笔终端核对不过的刷卡。只读，不落库。
import type {
  AbnormalPayment, StoreOrderApi, StoreOrderDetail, StoreOrderOpsRow, TerminalPaymentException,
} from "../contracts/store-order";
import { wait } from "./_wait";

const DAY = 86_400_000;
const T0 = Date.UTC(2026, 11, 20, 4, 0, 0);

function row(n: number, over: Partial<StoreOrderOpsRow["order"]>): StoreOrderOpsRow {
  const storeOrderNo = `SO26122000000${n}`;
  return {
    merchantNo: "M0001",
    merchantName: "海岸商行",
    order: {
      orderNo: storeOrderNo, storeOrderNo, payGroupNo: null, storeNo: "ST-M0001", orderChannel: "STORE", caller: "RETAIL",
      status: "COMPLETED", payState: "PAID", progress: null, paySummary: null, fulfillment: null,
      payAmount: 128000, refundedMinor: 0, currency: "TWD", itemSummary: "乌龙茶礼盒", itemCount: 2, cardLast4: null,
      checkoutAt: T0 + n * 3_600_000, createdAt: T0 + n * 3_600_000 - 120_000, paidAt: T0 + n * 3_600_000,
      orderKind: "NORMAL", remark: null, operatorNo: "SF0001", entry: "CASH", payOrderNo: null, collectState: null,
      refundState: null, paymentMethods: ["CASH"], refundedItemCount: 0, ...over,
    },
  };
}

const ORDERS: StoreOrderOpsRow[] = [
  row(1, { entry: "COLLECT_QR", payOrderNo: "PYO-DEMO-0001", paymentMethods: ["LINE_PAY"] }),
  row(2, { payState: "PARTIAL_REFUNDED", refundedMinor: 30000, entry: "TERMINAL_READER", cardLast4: "4242", payOrderNo: "PYO-DEMO-0002",
    paymentMethods: ["CARD"], refundedItemCount: 1 }),
  row(3, { payState: "UNPAID", status: "WAIT_PAY", paidAt: null, checkoutAt: null, entry: null, orderKind: "QUICK_PAY", itemSummary: null, itemCount: 0,
    paymentMethods: [] }),
  row(4, { payState: "CANCELLED", status: "CANCELLED", paidAt: null, checkoutAt: null, entry: "COLLECT_LINK", payOrderNo: "PYO-DEMO-0004", paymentMethods: [] }),
  // 店里自己收的：现金加外接刷卡机，到店服务做了一份
  row(5, { status: "FULFILLING", fulfillment: "STORE_VERIFY", caller: "BEAUTY", itemSummary: "肩颈护理", itemCount: 2,
    paymentMethods: ["CASH", "EXTERNAL_POS"] }),
];

function detail(r: StoreOrderOpsRow): StoreOrderDetail {
  const o = r.order;
  const paid = o.paidAt != null;
  return {
    order: r,
    items: o.itemCount ? [{ lineNo: "1", title: o.itemSummary ?? "", skuNo: "SK-DEMO-1", qty: o.itemCount, price: o.payAmount / o.itemCount,
      amount: o.payAmount, refundedQty: o.refundedItemCount, refundedMinor: o.refundedMinor }] : [],
    attempts: o.payOrderNo ? [{ attemptNo: `CA-${o.storeOrderNo}`, entry: o.entry ?? "COLLECT_QR", status: paid ? "SUCCEEDED" : "EXPIRED",
      amountMinor: o.payAmount, paidMinor: paid ? o.payAmount : null, refundedMinor: o.refundedMinor, currency: o.currency,
      payOrderNo: o.payOrderNo, terminalNo: o.cardLast4 ? "TM-DEMO-01" : null, payChannel: o.cardLast4 ? "NEWEBPAY_POS_CARD_ONETIME" : "LINEPAY", paymentMethod: o.paymentMethods[0] ?? null,
      channelTradeNo: null, cardBrand: o.cardLast4 ? "VISA" : null, cardLast4: o.cardLast4, failCode: null, operatorNo: o.operatorNo,
      createdAt: o.createdAt, paidAt: o.paidAt, settledAt: o.paidAt, expireAt: null }] : [],
    payments: paid ? [
      { recordNo: `PR-${o.storeOrderNo}-1`, purpose: "PAY", source: o.payOrderNo ? "STORE_COLLECT" : "OFFLINE", method: o.paymentMethods[0] ?? null,
        entry: o.payOrderNo ? o.entry : null, amountMinor: o.payAmount, currency: o.currency, status: "CONFIRMED", payOrderNo: o.payOrderNo, payChannel: null,
        exceptionReason: null, correctsRecordNo: null, refundNo: null, note: null, recordedBy: o.operatorNo, receivedAt: o.paidAt },
      ...(o.storeOrderNo === ORDERS[0].order.storeOrderNo ? [{ recordNo: `PR-${o.storeOrderNo}-2`, purpose: "PAY", source: "STORE_COLLECT", method: "LINE_PAY",
        entry: "COLLECT_QR", amountMinor: o.payAmount, currency: o.currency, status: "CONFIRMED", payOrderNo: "PYO-DEMO-0001-D", payChannel: "LINEPAY",
        exceptionReason: "DUPLICATE", correctsRecordNo: null, refundNo: null, note: null, recordedBy: null, receivedAt: (o.paidAt ?? 0) + 60_000 }] : []),
      ...(o.refundedMinor ? [{ recordNo: `PR-${o.storeOrderNo}-R`, purpose: "REFUND", source: "STORE_COLLECT", method: "CARD", entry: o.entry,
        amountMinor: -o.refundedMinor, currency: o.currency, status: "CONFIRMED", payOrderNo: o.payOrderNo, payChannel: null, exceptionReason: null,
        correctsRecordNo: `PR-${o.storeOrderNo}-1`, refundNo: "RF-DEMO-0002", note: null, recordedBy: "SF0002", receivedAt: (o.paidAt ?? 0) + DAY }] : []),
    ] : [],
    refunds: o.refundedMinor ? [{ no: "TR-DEMO-0002", kind: "CARD", status: "SUCCEEDED", amountMinor: o.refundedMinor, currency: o.currency,
      reason: "顾客退一件", payOrderNo: o.payOrderNo, refundNo: "RF-DEMO-0002", operatorNo: "SF0002", approverNo: null, failCode: null,
      createdAt: (o.paidAt ?? 0) + DAY - 60_000, settledAt: (o.paidAt ?? 0) + DAY }] : [],
    timeline: [
      { event: "PLACE", fromStatus: null, status: "WAIT_PAY", label: "已下单，待付款", action: "ORDER_PLACED", params: {}, operatorType: "MERCHANT", operatorNo: o.operatorNo, at: o.createdAt },
      ...(paid ? [{ event: "PAID", fromStatus: "WAIT_PAY", status: "COMPLETED", label: "付清", operatorType: "SYSTEM", operatorNo: null, at: o.paidAt }] : []),
      // 上一行没有代号，是加代号之前的旧行
      ...(o.refundedMinor ? [{ event: "REFUND_SUCCEEDED", fromStatus: "COMPLETED", status: "COMPLETED", label: "TERMINAL_REFUND",
        action: "STORE_TERMINAL_REFUNDED", params: { kind: "REFUND" }, operatorType: "MERCHANT", operatorNo: "SF0002", at: (o.paidAt ?? 0) + DAY }] : []),
    ],
    deliveries: o.fulfillment === "STORE_VERIFY" ? [{ orderLineNo: "LN-DEMO-1", skuNo: "SK-DEMO-1", title: o.itemSummary ?? "", spec: "60 min",
      dueQty: 2, doneQty: 1, units: [
        { unitNo: "FU-DEMO-1", ordinal: 1, state: "DONE", workOrderNo: "WO-DEMO-1", startedAt: o.paidAt, finishedAt: (o.paidAt ?? 0) + 3_600_000 },
        { unitNo: "FU-DEMO-2", ordinal: 2, state: "PENDING", workOrderNo: null, startedAt: null, finishedAt: null },
      ] }] : [],
    paymentExceptions: o.storeOrderNo === ORDERS[0].order.storeOrderNo ? [
      { amountMinor: o.payAmount, currency: o.currency, reason: "DUPLICATE", result: null, refundNo: null, detectedAt: (o.paidAt ?? 0) + 60_000, closedAt: null },
      { amountMinor: 5000, currency: o.currency, reason: "LATE", result: "RETURNED", refundNo: "RF-DEMO-0001", detectedAt: (o.paidAt ?? 0) + 120_000, closedAt: (o.paidAt ?? 0) + DAY },
    ] : [],
  };
}

const TERMINAL: TerminalPaymentException[] = [
  { attemptNo: "TP-DEMO-0009", entityNo: "M0001", storeNo: "ST-M0001", storeOrderNo: ORDERS[3].order.storeOrderNo, payOrderNo: "PYO-DEMO-0009",
    terminalNo: "TM-DEMO-01", paidMinor: 128000, currency: "TWD", status: "EXCEPTION", failCode: "LATE_PAYMENT", cardBrand: "VISA",
    cardLast4: "1881", paidAt: new Date(T0 + 5 * 3_600_000).toISOString(), settledAt: null, returnAttemptNo: null, returnStatus: null },
  { attemptNo: "TP-DEMO-0005", entityNo: "M0001", storeNo: "ST-M0001", storeOrderNo: ORDERS[1].order.storeOrderNo, payOrderNo: "PYO-DEMO-0005",
    terminalNo: "TM-DEMO-01", paidMinor: 5000, currency: "TWD", status: "RETURNED", failCode: "AMOUNT_MISMATCH", cardBrand: "MASTERCARD",
    cardLast4: "0036", paidAt: new Date(T0 - DAY).toISOString(), settledAt: new Date(T0 - DAY + 60_000).toISOString(),
    returnAttemptNo: "TR-DEMO-0005", returnStatus: "SUCCEEDED" },
];

const ABNORMAL: AbnormalPayment[] = [
  { merchantNo: "M0001", storeNo: "ST-M0001", storeOrderNo: ORDERS[0].order.storeOrderNo, payOrderNo: "PYO-DEMO-0001-D", reason: "DUPLICATE",
    paidMinor: 128000, returnMinor: 128000, currency: "TWD", payChannel: "LINEPAY", receivedAt: T0 + 3_660_000, refundNo: null, returnedAt: null,
    returnedBy: null },
  { merchantNo: "M0001", storeNo: "ST-M0001", storeOrderNo: ORDERS[1].order.storeOrderNo, payOrderNo: "PYO-DEMO-0006", reason: "AMOUNT_MISMATCH",
    paidMinor: 130000, returnMinor: 2000, currency: "TWD", payChannel: "LINEPAY", receivedAt: T0 - DAY, refundNo: "RF-DEMO-0006",
    returnedAt: T0 - DAY + 600_000, returnedBy: "SF0002" },
];

export const storeOrderMock: StoreOrderApi = {
  listStoreOrders: (q = {}) => {
    const day = (ms?: number | null) => (ms == null ? "" : new Date(ms).toISOString().slice(0, 10));
    const hit = ORDERS.filter(({ merchantNo, order: o }) =>
      (!q.merchantNo || merchantNo === q.merchantNo) && (!q.storeNo || o.storeNo === q.storeNo)
      && (!q.payState || o.payState === q.payState) && (!q.orderKind || o.orderKind === q.orderKind)
      && (!q.entry || o.entry === q.entry) && (!q.keyword || o.storeOrderNo === q.keyword || o.payOrderNo === q.keyword)
      && (!q.from || day(o.checkoutAt) >= q.from) && (!q.to || (!!o.checkoutAt && day(o.checkoutAt) <= q.to)));
    const size = q.size ?? 20, start = Number(q.cursor ?? 0);
    return wait({ items: hit.slice(start, start + size), nextCursor: start + size < hit.length ? String(start + size) : null });
  },
  getStoreOrder: (storeOrderNo) => {
    const r = ORDERS.find((x) => x.order.storeOrderNo === storeOrderNo);
    return r ? wait(detail(r)) : Promise.reject(new Error("NOT_FOUND"));
  },
  listTerminalPaymentExceptions: (status) => wait(TERMINAL.filter((x) => x.status === status)),
  listAbnormalPayments: (status) => wait(ABNORMAL.filter((x) => (status === "RETURNED") === !!x.returnedAt)),
};
