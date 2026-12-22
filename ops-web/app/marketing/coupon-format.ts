// 券与内容位表单共用的展示 / 换算。
import { fill } from "@/lib/use-copy";
import { money } from "@/lib/utils";
import type { Coupon } from "@/lib/types";
import type { MarketingCopy } from "./copy";

/** 券面额展示：折扣券存的是万分比（8500 = 85 折），与满减的"分"不是一回事。 */
export function couponValue(coupon: Coupon, c: MarketingCopy) {
  return coupon.type === "DISCOUNT" ? fill(c.discountValue, { n: (coupon.value / 1000).toFixed(1) }) : money(coupon.value);
}

export const toDatetimeLocal = (ms: number) => {
  const d = new Date(ms - new Date().getTimezoneOffset() * 60_000);
  return d.toISOString().slice(0, 16);
};
