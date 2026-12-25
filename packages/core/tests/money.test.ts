// 期望值取自抽取前各端旧实现的真实输出，不是照新代码写的。
import { describe, expect, it } from "vitest";
import {
  bpToPercent,
  formatMoney,
  groupedMajor,
  groupedMajorOfMinorText,
  majorOfMinorText,
  majorToMinor,
  minorToMajor,
  minorUnitsOf,
  parseMajorText,
  percentOfBp,
  percentToBp,
  toMajorText,
} from "../src/money";

const MINORS = [0, 1, 5, 99, 100, 12800, 123456789, -1, -100, -123456, 1.5, -0.4, NaN];
const NUMS = [
  "0.00", "0.01", "0.05", "0.99", "1.00", "128.00", "1,234,567.89",
  "-0.01", "-1.00", "-1,234.56", "0.02", "-0.00", "NaN.NaN",
];

describe("数字金额", () => {
  it("人民币、美元符号在前，迪拉姆在后", () => {
    expect(MINORS.map((x) => formatMoney(x, "CNY"))).toEqual(NUMS.map((n) => `¥${n}`));
    expect(MINORS.map((x) => formatMoney(x, "USD"))).toEqual(NUMS.map((n) => `$${n}`));
    expect(MINORS.map((x) => formatMoney(x, "AED"))).toEqual(NUMS.map((n) => `${n} د.إ`));
  });

  it("不带符号的千分位数字", () => {
    expect(MINORS.map((x) => groupedMajor(x))).toEqual(NUMS);
  });

  it("新台币 2 位小数（与 sys_market.currency_scale 一致），12800 是 128 元不是 12800 元", () => {
    expect(minorUnitsOf("TWD")).toBe(2);
    expect(formatMoney(12800, "TWD")).toBe("NT$128.00");
    expect(majorToMinor("128", minorUnitsOf("TWD"))).toBe(12800);
  });

  it("表里没有的币种：币种码代替符号，日元、韩元、越南盾没有小数位", () => {
    expect(formatMoney(12800, "SGD")).toBe("SGD 128.00");
    expect(["JPY", "KRW", "VND"].map((c) => formatMoney(12800, c))).toEqual(["JPY 12,800", "KRW 12,800", "VND 12,800"]);
  });

  it("输入框文本与反向换算", () => {
    expect(MINORS.map((x) => toMajorText(x))).toEqual([
      "0.00", "0.01", "0.05", "0.99", "1.00", "128.00", "1234567.89",
      "-0.01", "-1.00", "-1234.56", "0.01", "-0.00", "NaN",
    ]);
    expect(["0", "1", "1.005", "699.5", "12.345", "-1", "", "abc"].map((x) => majorToMinor(x)))
      .toEqual([0, 100, 100, 69950, 1235, -100, 0, NaN]);
  });

  it("万分比固定两位小数", () => {
    expect([0, 1, 60, 250, 10000].map(percentOfBp)).toEqual(["0.00%", "0.01%", "0.60%", "2.50%", "100.00%"]);
  });
});

describe("只换算、不定位数", () => {
  it("最小单位 → 元，按给定小数位", () => {
    expect([1250, 100, -1, 0].map((x) => minorToMajor(x))).toEqual([12.5, 1, -0.01, 0]);
    expect([minorToMajor(1250, 0), minorToMajor(1250, 3)]).toEqual([1250, 1.25]);
  });

  it("万分比与百分数互转", () => {
    expect([250, 10000, 1].map(bpToPercent)).toEqual([2.5, 100, 0.01]);
    expect(["2.5", 100, "0.01", ""].map(percentToBp)).toEqual([250, 10000, 1, 0]);
  });
});

describe("整数字符串金额", () => {
  it("超过 2^53 也不丢位", () => {
    const xs = ["0", "5", "69900", "1200", "9007199254740993"];
    expect(xs.map((x) => groupedMajorOfMinorText(x, 2))).toEqual(["0.00", "0.05", "699.00", "12.00", "90,071,992,547,409.93"]);
    expect(xs.map((x) => groupedMajorOfMinorText(x, 0))).toEqual(["0", "5", "69,900", "1,200", "9,007,199,254,740,993"]);
    expect(["0", "5", "69950"].map((x) => majorOfMinorText(x, 2))).toEqual(["0.00", "0.05", "699.50"]);
  });

  it("解析：精度超出、负数、空串一律拒绝，不四舍五入", () => {
    const xs = ["699", "699.5", "699.", "1,000", "0", "0.01", "699.001", "-1", "abc", "", ".5", "007", "12345678901234567890"];
    expect(xs.map((x) => parseMajorText(x, 2)))
      .toEqual(["69900", "69950", "69900", "100000", "0", "1", null, null, null, null, null, "700", null]);
    expect(xs.map((x) => parseMajorText(x, 0)))
      .toEqual(["699", null, null, "1000", "0", null, null, null, null, null, null, "7", null]);
  });
});
