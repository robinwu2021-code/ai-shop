// 覆盖范围：订单迟到款人工队列。mock 里没有迟到款。
import type { PayOpsApi } from "../contracts/payops";
import { notFound } from "@/lib/biz-error";
import { wait } from "./_wait";

export const payOpsMock: PayOpsApi = {
  orderPaymentResolutions: () => wait([]),
  refundOrderPaymentResolution: (payNo, paymentNo) =>
    notFound("订单支付异常", "Order payment exception", `${payNo}/${paymentNo}`),
};
