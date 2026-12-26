// 商城下单发出去、还没弄清结果的那一次。
//
// 不存收货地址（姓名、电话、住址）。没有地址就没法一字不差地重发，所以重进页面先用报价号查订单：
// 一份报价只能成一单，查到就是上次那一单；没查到再让人重填地址，用原报价、原下单号提交。
import { api } from "@/api";
import type { MallCollectionMethod, MallQuote } from "@/api/mall";

export interface PendingPlacement {
  /** 下单号，与报价一一对应 */
  key: string;
  quote: MallQuote;
  collectionMethod: MallCollectionMethod;
  /** 这份报价是按升级折算的 */
  upgrade: boolean;
}

const PAGE = 100;
const DAY = 86_400_000;

/** 这份报价生成的订单号；翻完全部订单都没有才返回 null。查询失败会抛，不能当成没有 */
export async function findPlacedOrder(storeNo: string, quote: MallQuote): Promise<string | null> {
  const until = Date.parse(quote.expiresAt ?? "");
  const candidates: string[] = [];
  for (let after: string | undefined; ;) {
    const rows = await api.mMallOrders(storeNo, { limit: PAGE, afterOrderNo: after });
    for (const { order } of rows) {
      if (!order?.orderNo) continue;
      // 列表里没有报价号，要逐单看详情；先按应付金额和下单时间筛一遍，时间与报价同出后端
      if (order.payable?.minor != null && String(order.payable.minor) !== String(quote.payable?.minor)) continue;
      const at = new Date(order.createdAt ?? "").getTime();
      if (at > until || at < until - DAY) continue;
      candidates.push(order.orderNo);
    }
    const last = rows[rows.length - 1]?.order?.orderNo;
    if (rows.length < PAGE || !last || last === after) break;
    after = last;
  }
  for (const orderNo of candidates.reverse()) {
    if ((await api.mMallOrder(storeNo, orderNo)).quote?.quoteNo === quote.quoteNo) return orderNo;
  }
  return null;
}
