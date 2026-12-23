import { describe, expect, it } from "vitest";
import { translate, type Locale } from "./i18n";
import { orderDiscountText } from "./order-discount";

const text = (locale: Locale, kind: string, name?: string | null) =>
  orderDiscountText((k) => translate(locale, k), { kind, name });

describe("零售订单的优惠种类", () => {
  it("会员价带后端给的等级名，三种语言都有种类名", () => {
    expect(text("zh", "MEMBER_PRICE", "金卡")).toBe("会员价 · 金卡");
    expect(text("zh-TW", "MEMBER_PRICE", "金卡")).toBe("會員價 · 金卡");
    expect(text("en", "MEMBER_PRICE", "Gold")).toBe("Member price · Gold");
  });

  it("其余已知种类各有各的名字，不落到「其他优惠」", () => {
    expect(["ACTIVITY", "COUPON", "MANUAL"].map((k) => text("zh", k, "甲")))
      .toEqual(["活动 · 甲", "优惠券 · 甲", "人工优惠 · 甲"]);
  });

  it("没有名字时只写种类：人工优惠没填原因", () => {
    expect(text("zh", "MANUAL", null)).toBe("人工优惠");
    expect(text("zh", "MANUAL", " ")).toBe("人工优惠");
  });

  it("认不得的种类仍有文字，带出原值", () => {
    expect(text("zh", "NEW_KIND", "某优惠")).toBe("其他优惠 (NEW_KIND) · 某优惠");
    expect(text("en", "NEW_KIND")).toContain("NEW_KIND");
  });
});
