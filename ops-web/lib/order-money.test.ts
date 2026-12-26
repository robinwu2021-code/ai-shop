import { readFileSync } from "node:fs";
import { afterEach, describe, expect, it } from "vitest";
import { formatMoney } from "./commerce-money";
import { useLocaleStore } from "./stores/locale";
import { compactAmount, money, orderMoney } from "./utils";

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

describe("compactAmount：首页 GMV 走势图纵轴，入参是分", () => {
  const initial = useLocaleStore.getState().locale;
  afterEach(() => useLocaleStore.setState({ locale: initial }));

  it.each([
    ["zh", "2.2万", "550", "0"],
    ["zh-TW", "2.2萬", "550", "0"],
    ["en", "22K", "550", "0"],
  ] as const)("%s", (locale, large, small, zero) => {
    useLocaleStore.setState({ locale });
    // 与统计卡、提示框的 money() 是同一个数：2200000 分 = 22,000 元
    expect(money(22_000_00, "TWD")).toBe("NT$22,000.00");
    expect(compactAmount(22_000_00)).toBe(large);
    expect(compactAmount(550_00)).toBe(small);
    expect(compactAmount(0)).toBe(zero);
  });

  it("首页纵轴用的是它，没有自己再除一次", () => {
    const page = readFileSync(new URL("../app/page.tsx", import.meta.url), "utf8");
    expect(page).toContain("tickFormatter={(v: number) => compactAmount(v)}");
    expect(page).not.toMatch(/\/\s*100/);
  });
});
