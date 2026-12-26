import type { Order } from "@/lib/types";

/** 订单的商家：门店单没有商家名快照，退到商家编号；两样都没有才是「—」 */
export const merchantText = (o: Pick<Order, "merchantName" | "merchantNo">) => o.merchantName || o.merchantNo || "—";
