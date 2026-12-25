// 覆盖范围：门店订单、终端收款、异常收款（只读）。
import { client } from "../http-client";
import { STORE_PAYMENT_LIST_LIMIT, type StoreOrderApi } from "../contracts/store-order";

export const storeOrderHttp: StoreOrderApi = {
  listStoreOrders: (q) => client.get("/ops/store-orders", q),
  getStoreOrder: (storeOrderNo) => client.post("/ops/store-order/detail", { storeOrderNo }),
  listTerminalPaymentExceptions: (status) => client.get("/ops/terminal-payments", { status, limit: STORE_PAYMENT_LIST_LIMIT }),
  listAbnormalPayments: (status) => client.get("/ops/abnormal-payments", { status, limit: STORE_PAYMENT_LIST_LIMIT }),
};
