// 金额。内部一律是最小货币单位的整数，只在显示与输入时换算。
// 不用 Intl.NumberFormat：小程序基础库对它支持不稳定，手写才能跨端一致。
//
// 小数位与后端 sys_market.currency_scale 一致：TWD 存 2 位（NT$1 = 100），收款只收整元是另一条规则
// （后端 CashStepPolicy），不影响这里的换算。

export interface Currency {
  code: string;
  symbol: string;
  minorUnits: number;
  symbolAfter: boolean;
}

export const CURRENCIES = {
  CNY: { code: "CNY", symbol: "¥", minorUnits: 2, symbolAfter: false },
  USD: { code: "USD", symbol: "$", minorUnits: 2, symbolAfter: false },
  AED: { code: "AED", symbol: "د.إ", minorUnits: 2, symbolAfter: true },
  TWD: { code: "TWD", symbol: "NT$", minorUnits: 2, symbolAfter: false },
  HKD: { code: "HKD", symbol: "HK$", minorUnits: 2, symbolAfter: false },
} as const satisfies Record<string, Currency>;

/** 没有小数位、也没有登记符号的币种 */
const ZERO_DECIMAL: ReadonlySet<string> = new Set(["JPY", "KRW", "VND"]);

function currencyOf(code: string): Currency | undefined {
  return (CURRENCIES as Record<string, Currency>)[code];
}

/** 小数位；表里没有的币种按 2 位（ISO 4217 的绝大多数） */
export function minorUnitsOf(code: string): number {
  return currencyOf(code)?.minorUnits ?? (ZERO_DECIMAL.has(code) ? 0 : 2);
}

function group(int: string): string {
  return int.replace(/\B(?=(\d{3})+(?!\d))/g, ",");
}

/** 最小单位 → 带千分位的数字，不带货币符号：-123456 → 「-1,234.56」 */
export function groupedMajor(minor: number, scale = 2): string {
  const abs = Math.abs(Math.round(minor));
  const factor = 10 ** scale;
  const frac = scale > 0 ? `.${String(abs % factor).padStart(scale, "0")}` : "";
  return `${minor < 0 ? "-" : ""}${group(String(Math.floor(abs / factor)))}${frac}`;
}

/** 带货币符号：「NT$1,234.56」。表里没有的币种用币种码代替符号 */
export function formatMoney(minor: number, code: string): string {
  const c = currencyOf(code);
  const num = groupedMajor(minor, minorUnitsOf(code));
  if (!c) return `${code} ${num}`;
  return c.symbolAfter ? `${num} ${c.symbol}` : `${c.symbol}${num}`;
}

/** 不带千分位与符号，用于输入框回填与导出：1250 → 「12.50」 */
export function toMajorText(minor: number, scale = 2): string {
  return minorToMajor(minor, scale).toFixed(scale);
}

/** 最小单位 → 「元」的数值，不定位数：1250 → 12.5。给还没统一格式的地方用，新页面用 formatMoney */
export function minorToMajor(minor: number, scale = 2): number {
  return minor / 10 ** scale;
}

/** 「元」→ 最小单位，多出的小数位四舍五入 */
export function majorToMinor(major: number | string, scale = 2): number {
  return Math.round(Number(major) * 10 ** scale);
}

// ── 整数字符串金额（商城的 `minor` 可到 19 位，超过 2^53，全程不经过 number）──

/** 「69900」→「699.00」。入参须是非负整数文本 */
export function majorOfMinorText(minor: string, scale: number): string {
  if (scale === 0) return minor;
  const s = minor.padStart(scale + 1, "0");
  return `${s.slice(0, -scale)}.${s.slice(-scale)}`;
}

/** 同上，带千分位 */
export function groupedMajorOfMinorText(minor: string, scale: number): string {
  const [int, frac] = majorOfMinorText(minor, scale).split(".");
  return frac === undefined ? group(int!) : `${group(int!)}.${frac}`;
}

/**
 * 输入的「699」「699.5」「1,000」→ 最小单位的整数文本；不合法返回 null。
 * 小数位超过精度直接拒绝，不四舍五入。
 */
export function parseMajorText(input: string, scale: number): string | null {
  const re = scale === 0 ? /^(\d{1,19})$/ : new RegExp(`^(\\d{1,17})(?:\\.(\\d{0,${scale}}))?$`);
  const m = re.exec(input.trim().replace(/,/g, ""));
  if (!m) return null;
  return (m[1]! + (m[2] ?? "").padEnd(scale, "0")).replace(/^0+(?=\d)/, "");
}

/** 万分比 → 百分比，固定两位小数：250 → 「2.50%」 */
export function percentOfBp(bp: number): string {
  return `${toMajorText(bp)}%`;
}

/** 万分比 → 百分数的数值：250 → 2.5 */
export function bpToPercent(bp: number): number {
  return bp / 100;
}

/** 百分数 → 万分比：「2.5」→ 250 */
export function percentToBp(percent: number | string): number {
  return Math.round(Number(percent) * 100);
}
