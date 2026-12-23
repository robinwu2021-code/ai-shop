import type { OpsActivityType, OpsPromoActivity } from "./types";

/**
 * 从新模型的「触发 × 优惠」换算出运营端显示用的活动类型（TDD-旧活动接口下线 §2.4）。
 * 认不出的组合回 `null`，页面显示原值。
 *
 * 放在类型文件之外：`lib/types` 里的导出会被接口文档生成器当成契约字段。
 */
export function opsActivityTypeOf(a: Pick<OpsPromoActivity, "triggerType" | "benefitType">): OpsActivityType | null {
  if (a.triggerType === "GROUP") return "GROUP";
  if (a.triggerType === "CUTOFF") return "CUTOFF";
  if (a.triggerType === "FISSION") return "FISSION";
  if (a.triggerType === "COMBO" || a.benefitType === "COMBO") return "COMBO";
  if (a.benefitType === "COUPON") return "COUPON";
  if (a.benefitType === "GIFT") return "BUY_GIFT";
  if (a.benefitType === "PRICE") return "FLASH";
  if (a.benefitType === "CUT") {
    return a.triggerType === "AMOUNT" ? "FULL_CUT" : a.triggerType === "QTY" ? "QTY_CUT" : "DIRECT_CUT";
  }
  return null;
}
