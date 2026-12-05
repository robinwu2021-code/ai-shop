// 支付订单页补充文案：终端建单信息、退款处理中提示。繁体由 zh 转换。
import type { PageCopy } from "@/lib/use-copy";

const zh = {
  colTerminal: "终端",
  fieldTerminalNo: "付款终端",
  fieldOperator: "终端建单员工",
  fieldCaptureState: "请款状态",
  fieldClientIp: "客户端地址",
  refundProcessingNote: "有退款正在处理中：渠道受理后要等渠道确认结果（信用卡通常在当晚批次之后，约 30 分钟起），处理完成前请不要重复退款，也不要当作失败。",
  st_refund_REQUESTED: "待处理",
  st_refund_PENDING_FIRST: "待一审",
  st_refund_PROCESSING: "处理中，等待渠道确认",
  st_refund_DISPATCHED: "处理中，等待渠道确认",
  st_refund_SUCCEEDED: "已退款",
  st_refund_FAILED: "失败",
  st_refund_REJECTED: "已驳回",
};

const en: typeof zh = {
  colTerminal: "Terminal",
  fieldTerminalNo: "Payment terminal",
  fieldOperator: "Created by (terminal staff)",
  fieldCaptureState: "Capture status",
  fieldClientIp: "Client address",
  refundProcessingNote: "A refund is being processed: after the channel accepts it, the result still has to be confirmed by the channel (for cards usually after the evening batch, from about 30 minutes). Don't refund again and don't treat it as failed until it finishes.",
  st_refund_REQUESTED: "Requested",
  st_refund_PENDING_FIRST: "Awaiting review",
  st_refund_PROCESSING: "Processing, awaiting channel confirmation",
  st_refund_DISPATCHED: "Processing, awaiting channel confirmation",
  st_refund_SUCCEEDED: "Refunded",
  st_refund_FAILED: "Failed",
  st_refund_REJECTED: "Rejected",
};

export const ORDERS_COPY: PageCopy<typeof zh> = { zh, en };
export const REFUND_PROCESSING = new Set(["PROCESSING", "DISPATCHED"]);
