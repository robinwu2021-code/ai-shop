import { describe, expect, it } from "vitest";
import { money, orderMoney } from "./utils";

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
