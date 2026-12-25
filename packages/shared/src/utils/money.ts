// 当前市场的货币。格式化与换算在 @ai-shop/core/money，这里只补「不传币种就用当前市场」。
//
// 当前货币由 stores/market 设定；这里保留一个模块级 holder，
// 让非组件上下文（mock、格式化函数）也能拿到，避免把 store 依赖倒灌进 shared/。
import { formatMoney, majorToMinor, minorUnitsOf, toMajorText } from "@ai-shop/core/money";
import { DEFAULT_MARKET, MARKETS } from "@shared/utils/constants";
import type { CurrencyCode } from "@shared/types";

const defaultCurrency: CurrencyCode = MARKETS.find((m) => m.id === DEFAULT_MARKET)?.currency ?? "CNY";

let current: CurrencyCode = defaultCurrency;

export function setCurrentCurrency(code: CurrencyCode): void {
  current = code;
}

export function currentCurrency(): CurrencyCode {
  return current;
}

/** 是不是市场在用的货币（可切换的那几种） */
export function isMarketCurrency(code: string): code is CurrencyCode {
  return MARKETS.some((m) => m.currency === code);
}

/**
 * 最小单位 → 展示字符串。
 * @param minor 最小货币单位整数
 * @param code  不传则用当前市场货币
 */
export function money(minor: number, code: string = current): string {
  return formatMoney(minor, code);
}

/** 展示用「元」数值，不带符号（用于输入框回填） */
export function toMajor(minor: number, code: string = current): string {
  return toMajorText(minor, minorUnitsOf(code));
}

/** 「元」→ 最小单位（下单提交前用） */
export function toMinor(major: number | string, code: string = current): number {
  return majorToMinor(major, minorUnitsOf(code));
}
