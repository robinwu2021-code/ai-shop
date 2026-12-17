// 覆盖范围：订单迟到款人工队列（ai-shop 自己的订单事实）。支付单、退款、异常等在 near-pay 的支付中心页签里看。
import { client } from "../http-client";
import type { PayOpsApi } from "../contracts/payops";

const enc = encodeURIComponent;

export const payOpsHttp: PayOpsApi = {
  orderPaymentResolutions: (status) => client.get("/ops/order-payment-resolutions", { status }),
  refundOrderPaymentResolution: (payNo, paymentNo) =>
    client.post(`/ops/order-payment-resolutions/${enc(payNo)}/${enc(paymentNo)}/refund`),
};
