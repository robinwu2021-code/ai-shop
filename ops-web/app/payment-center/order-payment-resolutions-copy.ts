// 订单迟到款人工队列文案。繁体由 zh 转换。
import type { PageCopy } from "@/lib/use-copy";

const zh = {
  orderNo: "原订单号",
  paymentNo: "原支付号",
  amount: "金额",
  reason: "原因",
  status: "状态",
  stResolved: "已退款",
  stRefunding: "退款核对中",
  stManual: "人工待核对",
  refund: "原退款执行 / 错误",
  actions: "操作",
  confirm: "核对原款后继续原路退款？订单保持关闭，渠道未知结果需人工核对。",
  resume: "查询 / 继续原退款",
  refundAction: "按原单退款",
  title: "订单迟到款人工队列",
  note: "取消或关单后的到账款由运营核对后按原单退款，不自动恢复订单。缺少历史支付坐标或事实不符时需另行人工核对。",
  fManual: "待核对",
  all: "全部",
  empty: "没有这个状态的订单支付异常。",
};

const en: typeof zh = {
  orderNo: "Original order",
  paymentNo: "Original payment",
  amount: "Amount",
  reason: "Reason",
  status: "Status",
  stResolved: "Refunded",
  stRefunding: "Refund being verified",
  stManual: "Manual review",
  refund: "Original refund / error",
  actions: "Actions",
  confirm: "Continue the original refund after checking the payment? The order stays closed; unknown outcomes require review.",
  resume: "Query / continue original refund",
  refundAction: "Refund original payment",
  title: "Late order payment review",
  note: "Payments after cancellation or closure need manual review and a refund against the original payment. Orders stay closed. Missing or conflicting original facts require investigation.",
  fManual: "Needs review",
  all: "All",
  empty: "No order payment exceptions in this state.",
};

export const ORDER_PAYMENT_RESOLUTIONS_COPY: PageCopy<typeof zh> = { zh, en };
