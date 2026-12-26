import { afterEach, describe, expect, it } from "vitest";
import { formatMoney } from "./commerce-money";
import { useLocaleStore } from "./stores/locale";
import { money, orderMoney } from "./utils";

describe("money 的符号不随界面语言变", () => {
  const initial = useLocaleStore.getState().locale;
  afterEach(() => useLocaleStore.setState({ locale: initial }));

  it.each(["zh", "zh-TW", "en"] as const)("%s", (locale) => {
    useLocaleStore.setState({ locale });
    expect(money(123450, "TWD")).toBe("NT$1,234.50");
    expect(orderMoney(-6550, "TWD")).toBe("-NT$65.50");
    // 与商城金额同一套符号
    for (const currency of ["TWD", "CNY", "USD", "HKD"]) {
      expect(money(123450, currency)).toBe(formatMoney({ currency, minor: "123450" }));
    }
  });
});

describe("orderMoney", () => {
  it("台币、人民币各按自己的符号", () => {
    expect(orderMoney(6550, "TWD")).toBe(money(6550, "TWD"));
    expect(orderMoney(6550, "TWD")).toContain("NT$");
    expect(orderMoney(6550, "CNY")).toBe("¥65.50");
  });
  it("没有币种时只有数字，不当成人民币", () => {
    for (const none of [null, undefined, ""]) expect(orderMoney(123450, none)).toBe("1,234.50");
  });
});
