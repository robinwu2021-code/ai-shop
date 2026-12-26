// 覆盖范围：订单管理（P-4.1）。
import * as db from "@/lib/mock/db";
import { STUCK_MINUTES } from "@/lib/constants";
import { isCustomerPhone } from "@/lib/customer-phone";
import { ORDER_TRANSITIONS, PROXY_CANCELLABLE } from "@/lib/types";
import type { ExceptionKind, Order, OrderException, ProxyLimit } from "@/lib/types";
import type { OrderApi } from "../contracts/order";
import { fail, notFound } from "@/lib/biz-error";
import { wait } from "./_wait";

type ImpactMockOrder = Order & { storeNo?: string; storeName?: string };

/**
 * 按门店筛。种子订单大多没带 storeNo（早于「一单一店」），
 * 这种单退一步按门店所属主体匹配 —— 否则门店详情里的订单页签在 mock 下永远是空的。
 */
function storeHit(storeNo: string | undefined, o: ImpactMockOrder): boolean {
  if (!storeNo) return true;
  if (o.storeNo) return o.storeNo === storeNo;
  const store = db.stores.find((s) => s.storeNo === storeNo);
  return !!store && store.merchantNo === o.merchantNo;
}
function cancellationGroup(orderNo: string): ImpactMockOrder[] {
  const target = db.orders.find((o) => o.orderNo === orderNo || o.parentNo === orderNo);
  if (!target) notFound("订单", "Order", orderNo);
  return target.parentNo ? db.orders.filter((o) => o.parentNo === target.parentNo) : [target];
}

function find(orderNo: string): Order {
  const o = db.orders.find((x) => x.orderNo === orderNo);
  if (!o) notFound("订单", "Order", orderNo);
  return o;
}

/**
 * 把一条订单算成异常单；不异常返回 null。
 *
 * 实时算 —— 见 contracts/order.ts 里 listExceptionOrders 的说明。
 */
function toException(o: Order): OrderException | null {
  const thresholdMinutes = STUCK_MINUTES[o.status];
  if (thresholdMinutes == null) return null; // 终态不设时限
  const since = o.statusAt ?? o.paidAt ?? o.createdAt;
  const stuckMinutes = Math.floor((Date.now() - new Date(since).getTime()) / 60_000);
  if (stuckMinutes <= thresholdMinutes) return null;
  // 待支付超时还没关单 = 关单任务本身出了问题，与"卡住"不是一回事，处置也不同
  const kind: ExceptionKind = o.status === "WAIT_PAY" ? "PAY_TIMEOUT" : "STUCK";
  return { order: o, kind, stuckMinutes, thresholdMinutes };
}

/**
 * 代客下单能选的履约方式：**到点自取那几种**。
 * 快递 / 自送 / 上门都要收货地址，而地址是顾客的个人信息、客服也没法当面核对。
 */
/** 代客限额（mock 内存态）。默认与后端出厂值一致：单笔 2000 元 · 每人每天 20 笔 */
const proxyLimit: ProxyLimit = {
  maxAmountMinor: 200_000, maxPerDay: 20, updatedAt: null, updatedBy: null,
};

const PROXY_FULFILLMENTS = ["STORE_PICKUP", "NEIGHBOR_PICKUP", "STORE_VERIFY"];

export const orderMock: OrderApi = {
  listOrders: (q = {}) =>
    wait(
      db.paginate(db.orders, q.page, q.size, (o) =>
        db.scopeHit(q, o) &&
        db.eqHit(q.status, o.status) &&
        db.eqHit(q.fulfillType, o.fulfillType) &&
        db.eqHit(q.trafficSource, o.trafficSource) &&
        storeHit(q.storeNo, o) &&
        db.kwHit(q.keyword, o.orderNo, o.parentNo, o.merchantName, o.buyerNickname),
      ),
    ),

  // async：同步 throw 拿不到 rejected promise（见 mocks/merchant.ts 顶部说明）
  getOrder: async (orderNo) => {
    const o = db.orders.find((x) => x.orderNo === orderNo);
    if (!o) notFound("订单", "Order", orderNo);
    return wait(o);
  },

  listSiblingOrders: (parentNo) => wait(db.orders.filter((o) => o.parentNo === parentNo)),

  listExceptionOrders: (q = {}) => {
    const all = db.orders
      .map(toException)
      .filter((e): e is OrderException => e !== null)
      // 卡得越久越靠前：队列的意义就是先处理最久的那条
      .sort((a, b) => b.stuckMinutes - a.stuckMinutes);
    return wait(
      db.paginate(all, q.page, q.size, (e) =>
        db.eqHit(q.kind, e.kind) && db.kwHit(q.keyword, e.order.orderNo, e.order.merchantName, e.order.buyerNickname),
      ),
    );
  },

  interveneOrder: async ({ orderNo, to, remark }) => {
    const o = find(orderNo);
    if (!remark.trim()) fail("人工改状态必须写原因 —— 这是覆盖了系统的判断", "Changing the state by hand needs a reason — it overrides the system's own judgement");
    // 人工干预也走状态机：绕过去就等于这套状态机不存在
    db.assertTransition(ORDER_TRANSITIONS, o.status, to, "订单", "Order");
    db.orderInterventions.unshift({
      orderNo, from: o.status, to, remark: remark.trim(), operator: "admin", at: new Date().toISOString(),
    });
    o.status = to;
    o.statusAt = new Date().toISOString();
    return wait(o, 350);
  },

  listOrderInterventions: (orderNo) => wait(db.orderInterventions.filter((x) => x.orderNo === orderNo)),

  getCancellationImpact: async (orderNo) => {
    const group = cancellationGroup(orderNo);
    if (group.some((o) => !PROXY_CANCELLABLE.includes(o.status))) {
      return wait({ canCancel: false, blockedCode: "ORDER_STATE_ILLEGAL" } as const);
    }
    const first = group[0]!;
    return wait({ canCancel: true as const, requestedOrderNo: orderNo, payOrderNo: first.parentNo || first.orderNo,
      totalPayableMinor: group.reduce((sum, o) => sum + o.payAmount, 0), currency: first.currency || "CNY",
      affectedOrders: group.map((o) => ({ subOrderNo: o.orderNo, merchantNo: o.merchantNo,
        merchantName: o.merchantName ?? "", storeNo: o.storeNo || null, storeName: o.storeName || null,
        payableMinor: o.payAmount, status: o.status })),
    });
  },

  proxyCancelOrder: async ({ orderNo, reason }) => {
    const group = cancellationGroup(orderNo);
    if (!reason.trim()) fail("代客取消必须写原因，否则用户来问时没人说得清", "Cancelling for a customer needs a reason");
    if (group.some((o) => !PROXY_CANCELLABLE.includes(o.status))) {
      fail("只有未付款的单能代客取消", "Only unpaid orders can be cancelled for the customer");
    }
    const at = new Date().toISOString();
    for (const o of group) {
      db.orderInterventions.unshift({ orderNo: o.orderNo, from: o.status, to: "CANCELLED",
        remark: `代客取消：${reason.trim()}`, operator: "admin", at });
      o.status = "CANCELLED";
      o.statusAt = at;
    }
    return wait(group.find((o) => o.orderNo === orderNo) || group[0]!, 350);
  },

  getProxyLimit: async () => wait({ ...proxyLimit }),

  saveProxyLimit: async (v) => {
    // 与后端同一条：0 不是「不限」而是把整条路关死 —— 想关功能该去收权限码
    if (!(v.maxAmountMinor > 0) || !(v.maxPerDay > 0)) {
      fail("限额必须大于 0", "Both limits have to be greater than zero");
    }
    Object.assign(proxyLimit, v, { updatedAt: new Date().toISOString(), updatedBy: "admin" });
    return wait({ ...proxyLimit }, 300);
  },

  createProxyOrder: async ({ userNo, phone, merchantNo, fulfillType, payMode, items, reason }) => {
    /*
     * 顾客要么是人档里的 userNo，要么是一个完整手机号（后端按它建号）。
     * 两个都没有 = 一张没有主人的订单：顾客看不到、付不了、也退不了。
     */
    if (!userNo?.trim() && !isCustomerPhone(phone)) {
      fail("请先选顾客，或填写完整手机号", "Pick the customer, or type their full phone number");
    }
    if (!reason.trim()) fail("代客下单必须写原因 —— 它绕过了用户自主下单", "A proxy order needs a reason — it bypasses the customer ordering for themselves");
    if (!items.length) fail("至少要选一个商品", "Pick at least one item");
    // 快递/自送/上门要收货地址，而客服不该替顾客填地址（也没法核对）
    if (!PROXY_FULFILLMENTS.includes(fulfillType)) {
      fail("代客下单只能选到点自取：要送货得顾客自己在 App 里下，地址得他自己选", "Proxy orders are pickup-only — delivery needs the customer to place it themselves so they pick the address");
    }

    const merchant = db.merchants.find((x) => x.merchantNo === merchantNo);
    if (!merchant) notFound("商家", "Merchant", merchantNo);
    const person = db.opsMembers.find((m) => "U-" + m.personNo === userNo);
    const tail = person?.phoneTail ?? phone?.slice(-4);

    const lines = items.map(({ skuNo, qty }) => {
      const sku = db.skus.find((x) => x.skuNo === skuNo);
      if (!sku) notFound("商品", "Item", skuNo);
      // 一次只能下一个商家的货：全站按商家拆单（E3），混着下会拆出一张对不上的单
      if (sku.merchantNo !== merchantNo) fail(`${sku.title.zh} 不属于所选商家，跨商家请分开下单`, `${sku.title.en ?? sku.title.zh} belongs to another merchant — place separate orders`);
      if (sku.status !== "ON_SALE") fail(`${sku.title.zh} 当前不可售（${sku.status}）`, `${sku.title.en ?? sku.title.zh} is not on sale (${sku.status})`);
      if (!Number.isInteger(qty) || qty <= 0) fail("数量必须是正整数", "Quantity must be a positive whole number");
      if (qty > sku.stock) fail(`${sku.title.zh} 库存不足，仅剩 ${sku.stock}`, `${sku.title.en ?? sku.title.zh} is short on stock — only ${sku.stock} left`);
      const price = sku.prices.CN;
      if (price == null) fail(`${sku.title.zh} 缺少价格，无法下单`, `${sku.title.en ?? sku.title.zh} has no price and cannot be ordered`);
      return { sku, line: { skuNo, title: sku.title.zh, qty, price } };
    });

    // 校验全部通过后才扣库存：中途抛错会留下扣了一半的库存
    for (const { sku, line } of lines) sku.stock -= line.qty;

    const now = new Date().toISOString();
    const seq = db.orders.length + 1;
    const order: Order = {
      orderNo: `SO${now.slice(0, 10).replace(/-/g, "")}P${seq}`,
      parentNo: `PO${now.slice(0, 10).replace(/-/g, "")}P${seq}`,
      // 代客下单**不代付款**：线下付落「待线下付」（当面付给商家），线上付落「待支付」
      status: payMode === "OFFLINE" ? "WAIT_OFFLINE_PAY" : "WAIT_PAY",
      merchantNo, merchantName: merchant.name,
      communityNo: "", communityName: "",
      fulfillType,
      // 归因照常按顾客算 —— 硬写 PLATFORM 会让商家为自己带来的客人多付佣金。
      // mock 里没有归因数据，所以留空由后端决定，不在这儿编一个
      trafficSource: "PLATFORM",
      buyerNickname: tail ? `尾号 ${tail}` : (userNo ?? ""),
      items: lines.map((x) => x.line),
      payAmount: lines.reduce((s, x) => s + x.line.price * x.line.qty, 0),
      currency: "CNY",
      createdAt: now, paidAt: null, statusAt: now,
    };
    db.orders.unshift(order);
    db.orderInterventions.unshift({
      orderNo: order.orderNo, from: "WAIT_PAY", to: "WAIT_PAY",
      remark: `代客下单：${reason.trim()}`, operator: "admin", at: now,
    });
    return wait(order, 400);
  },
};
