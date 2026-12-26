import { zoneOfMarket } from "@ai-shop/core/datetime";
import { majorToMinor, minorToMajor } from "@ai-shop/core/money";
import { clsx, type ClassValue } from "clsx";
import { extendTailwindMerge } from "tailwind-merge";
import { useLocaleStore } from "@/lib/stores/locale";
import { DEFAULT_CURRENCY } from "@/lib/constants";

/**
 * 把七档字阶登记成 tailwind-merge 的一个「冲突组」。
 *
 * **不登记的后果**：`txt-*` 是 globals.css 里手写的类，tailwind-merge 不认识它们，
 * 于是组件自带的档位与调用点传进来的档位**会同时留在 class 上** ——
 * 两个类都设 font-size、都是单类选择器，谁生效只由 globals.css 里的先后决定。
 *
 * 2026-09-09 真实页面体检在 `/jobs` 上一次报出 12 处：`HelpNote` 的 base 带 `txt-body`，
 * 而调用点传了 `txt-caption`（密集行里要 12px）。当时是 caption 赢 —— 因为它在
 * globals.css 里写在后面，**纯属凑巧**。调换两行的位置，那 12 处就会静默变成 14px。
 *
 * 登记之后语义回到正常：**调用点覆盖组件默认**，而且只留一个类。
 */
const twMerge = extendTailwindMerge({
  extend: {
    classGroups: {
      "font-size": [
        { txt: ["display", "title", "heading", "body", "strong", "label", "caption"] },
      ],
    },
  },
});

export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs));
}

const TAG: Record<string, string> = { zh: "zh-CN", "zh-TW": "zh-TW", en: "en-US" };
// 当前 locale 的 Intl tag（非 React 处读 store 快照；随下次渲染生效）。
function localeTag() {
  return TAG[useLocaleStore.getState().locale] ?? "zh-CN";
}

const MONEY_TAG = "zh-CN";

/**
 * 金额展示。**入参是最小货币单位整数（分）**，与契约一致（见 lib/types/common.ts）——
 * 页面拿到的 payAmount 是 12800，不是 128。在这里除以 100，别在页面里各除各的。
 * 多市场（矩阵 P-17.1.3）时 currency 由数据带下来，不要在页面写死。
 *
 * **符号不随界面语言变**：台币三语都写「NT$」。按 zh-TW 格式化时台币是「$」，与美元分不开；
 * 固定用 zh-CN，得到的 NT$ / ¥ / US$ / HK$ 与商城金额（lib/commerce-money.ts）的符号表一致。
 */
export function money(minorAmount: number, currency = DEFAULT_CURRENCY) {
  return new Intl.NumberFormat(MONEY_TAG, { style: "currency", currency }).format(minorToMajor(minorAmount ?? 0));
}

/** 单据金额。币种由后端给，后端也取不到时只显示数字、不带货币符号 —— 不猜成人民币。 */
export function orderMoney(minorAmount: number, currency?: string | null) {
  return currency ? money(minorAmount, currency)
    : new Intl.NumberFormat(localeTag(), { minimumFractionDigits: 2 }).format(minorToMajor(minorAmount ?? 0));
}

/** 图表刻度用的金额缩写。入参同 {@link money} 是分；简体「2.2万」、繁体「2.2萬」、英文「22K」，不带货币符号。 */
export function compactAmount(minorAmount: number) {
  return new Intl.NumberFormat(localeTag(), { notation: "compact", maximumFractionDigits: 1 }).format(minorToMajor(minorAmount));
}

/** 表单里按元填的金额 → 分。填的不是「非负、最多两位小数」就给 null，由调用方拦住提交。 */
export function yuanToMinor(input: string): number | null {
  return /^\d+(\.\d{1,2})?$/.test(input.trim()) ? majorToMinor(input) : null;
}

/** 毫秒 → `datetime-local` 输入框的值（本地时区，精确到分）。 */
export function toDatetimeLocal(ms: number) {
  return new Date(ms - new Date(ms).getTimezoneOffset() * 60_000).toISOString().slice(0, 16);
}

/**
 * 时间展示（UTC → 按 locale 简写）。
 *
 * **同时收 ISO 串与毫秒时间戳**：后端的时间字段一律是 `long`（毫秒），
 * 而这里此前只声明 `string` —— 运行时 `new Date(number)` 照样能用，
 * 所以这个谎言一直没被发现，代价是类型层说不出真话。
 * 放宽签名而不是改后端：毫秒是后端全域的一致口径。
 */
export function fmtTime(at?: string | number | null) {
  if (at === null || at === undefined || at === "" || at === 0) return "-";
  const d = new Date(at);
  return Number.isNaN(d.getTime()) ? "-" : d.toLocaleString(localeTag());
}

/** 同 {@link fmtTime}，按这一行所属市场的当地时间；市场没给或不认识时与 fmtTime 相同 */
export function fmtMarketTime(at: string | number | null | undefined, market: string | null | undefined) {
  const timeZone = zoneOfMarket(market);
  const plain = fmtTime(at);
  return timeZone && plain !== "-" ? new Date(at!).toLocaleString(localeTag(), { timeZone }) : plain;
}
