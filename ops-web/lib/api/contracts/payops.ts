// 覆盖范围：订单迟到款人工队列。金额一律最小单位。

export interface OrderPaymentResolutionRow {
  payNo: string;
  paymentNo: string;
  reason: string;
  status: string;
  amountMinor: number;
  currency: string;
  refundNo: string | null;
  refundErrorCode: string | null;
  canRefund: boolean;
}

export interface PayOpsApi {
  orderPaymentResolutions(status?: string): Promise<OrderPaymentResolutionRow[]>;
  refundOrderPaymentResolution(payNo: string, paymentNo: string): Promise<OrderPaymentResolutionRow>;
}
