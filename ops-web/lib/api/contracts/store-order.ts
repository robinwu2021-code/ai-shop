// 覆盖范围：门店订单、终端收款、异常收款三个只读页（TDD-运营端门店订单与异常收款页面）。
// 字段照后端 OrderPageQueryService（OpsRow / OpsDetail）、StoreTerminalRefundService.ExceptionCase、AbnormalPaymentService.Item。
// 金额都是最小货币单位；门店订单与异常收款的时间是毫秒，终端收款的时间是 ISO 串。

export type StoreOrderPayState = "UNPAID" | "PAID" | "PARTIAL_REFUNDED" | "REFUNDED" | "CANCELLED" | "PLATFORM_PAID";
export type StoreOrderKind = "NORMAL" | "QUICK_PAY" | "DINE_BATCH";

/** `keyword`：完整的订单号或支付单号，选了门店再认本地单号；`from` / `to` 按结帐日期（yyyy-MM-dd） */
export interface StoreOrderQ {
  merchantNo?: string;
  storeNo?: string;
  payState?: StoreOrderPayState;
  orderKind?: StoreOrderKind;
  entry?: string;
  keyword?: string;
  from?: string;
  to?: string;
  cursor?: string;
  size?: number;
}

export interface StoreOrderRow {
  orderNo: string;
  storeOrderNo: string;
  payGroupNo?: string | null;
  storeNo: string;
  orderChannel: string;
  caller?: string | null;
  status: string;
  payState: string;
  progress?: string | null;
  paySummary?: string | null;
  fulfillment?: string | null;
  payAmount: number;
  refundedMinor: number;
  currency: string;
  itemSummary?: string | null;
  itemCount: number;
  cardLast4?: string | null;
  checkoutAt?: number | null;
  createdAt: number;
  paidAt?: number | null;
  orderKind: string;
  remark?: string | null;
  operatorNo?: string | null;
  entry?: string | null;
  payOrderNo?: string | null;
  collectState?: string | null;
  refundState?: string | null;
  /** 已入账收款的方式，去重；没收款或没记方式的是空数组 */
  paymentMethods: string[];
  /** 已退几件，各行合计；只退金额、没选商品的不计 */
  refundedItemCount: number;
}

/** `merchantName`：下单时的快照，没有快照的是现名 */
export interface StoreOrderOpsRow {
  merchantNo: string;
  merchantName?: string | null;
  order: StoreOrderRow;
}

export interface StoreOrderPage {
  items: StoreOrderOpsRow[];
  nextCursor?: string | null;
}

export interface StoreOrderItem {
  lineNo: string;
  title: string;
  skuNo?: string | null;
  qty: number;
  price: number;
  amount: number;
  refundedQty: number;
  refundedMinor: number;
}

export interface StoreOrderAttempt {
  attemptNo: string;
  entry: string;
  status: string;
  amountMinor: number;
  paidMinor?: number | null;
  refundedMinor: number;
  currency: string;
  payOrderNo?: string | null;
  terminalNo?: string | null;
  payChannel?: string | null;
  paymentMethod?: string | null;
  channelTradeNo?: string | null;
  cardBrand?: string | null;
  cardLast4?: string | null;
  failCode?: string | null;
  operatorNo?: string | null;
  createdAt?: number | null;
  paidAt?: number | null;
  settledAt?: number | null;
  expireAt?: number | null;
}

/** 收款流水；退款为负数 */
export interface StoreOrderPayment {
  recordNo: string;
  purpose?: string | null;
  source?: string | null;
  method?: string | null;
  entry?: string | null;
  amountMinor: number;
  currency: string;
  status: string;
  payOrderNo?: string | null;
  payChannel?: string | null;
  exceptionReason?: string | null;
  correctsRecordNo?: string | null;
  refundNo?: string | null;
  note?: string | null;
  recordedBy?: string | null;
  receivedAt?: number | null;
}

export interface StoreOrderRefund {
  no: string;
  kind: string;
  status: string;
  amountMinor: number;
  currency: string;
  reason?: string | null;
  payOrderNo?: string | null;
  refundNo?: string | null;
  operatorNo?: string | null;
  approverNo?: string | null;
  failCode?: string | null;
  createdAt?: number | null;
  settledAt?: number | null;
}

export interface StoreOrderEvent {
  event: string;
  fromStatus?: string | null;
  status?: string | null;
  /** 后端存的简体原文；`action` 为空时显示它 */
  label?: string | null;
  /** 操作代号（后端 OrderLogAction）与参数；加代号之前的旧行没有 */
  action?: string | null;
  params?: Record<string, string> | null;
  operatorType?: string | null;
  operatorNo?: string | null;
  at?: number | null;
}

/** 一行服务的交付进度；一份一条 `units`，退掉的也在里面 */
export interface StoreOrderDelivery {
  orderLineNo: string;
  skuNo?: string | null;
  title: string;
  spec?: string | null;
  dueQty: number;
  doneQty: number;
  units: StoreOrderDeliveryUnit[];
}

export interface StoreOrderDeliveryUnit {
  unitNo: string;
  ordinal: number;
  state: string;
  workOrderNo?: string | null;
  startedAt?: number | null;
  finishedAt?: number | null;
}

/** 多收的付款，只供显示，不算进订单金额；`result` 为空是待处理 */
export interface StoreOrderPaymentException {
  amountMinor: number;
  currency: string;
  reason: string;
  result?: string | null;
  refundNo?: string | null;
  detectedAt: number;
  closedAt?: number | null;
}

export interface StoreOrderDetail {
  order: StoreOrderOpsRow;
  items: StoreOrderItem[];
  attempts: StoreOrderAttempt[];
  payments: StoreOrderPayment[];
  refunds: StoreOrderRefund[];
  timeline: StoreOrderEvent[];
  deliveries: StoreOrderDelivery[];
  paymentExceptions: StoreOrderPaymentException[];
}

export type TerminalExceptionStatus = "EXCEPTION" | "RETURNED";

/** 核对不过、没记进订单的终端刷卡收款；`returnAttemptNo` / `returnStatus` 是最近一次退回申请 */
export interface TerminalPaymentException {
  attemptNo: string;
  entityNo: string;
  storeNo: string;
  storeOrderNo: string;
  payOrderNo?: string | null;
  terminalNo?: string | null;
  paidMinor: number;
  currency: string;
  status: string;
  failCode?: string | null;
  cardBrand?: string | null;
  cardLast4?: string | null;
  paidAt?: string | null;
  settledAt?: string | null;
  returnAttemptNo?: string | null;
  returnStatus?: string | null;
}

export type AbnormalPaymentStatus = "PENDING" | "RETURNED";

/** `reason`：DUPLICATE 重复、AMOUNT_MISMATCH 多收、LATE 取消后才到；`returnMinor` 是该退回的金额 */
export interface AbnormalPayment {
  merchantNo: string;
  storeNo: string;
  storeOrderNo: string;
  payOrderNo: string;
  reason: string;
  paidMinor: number;
  returnMinor: number;
  currency: string;
  payChannel?: string | null;
  receivedAt?: number | null;
  refundNo?: string | null;
  returnedAt?: number | null;
  returnedBy?: string | null;
}

/** 两个待办列表后端都不翻页，一次最多给这么多条 */
export const STORE_PAYMENT_LIST_LIMIT = 200;

export interface StoreOrderApi {
  listStoreOrders(q?: StoreOrderQ): Promise<StoreOrderPage>;
  getStoreOrder(storeOrderNo: string): Promise<StoreOrderDetail>;
  listTerminalPaymentExceptions(status: TerminalExceptionStatus): Promise<TerminalPaymentException[]>;
  listAbnormalPayments(status: AbnormalPaymentStatus): Promise<AbnormalPayment[]>;
}
