import { hourMinute, isoDate } from "@shared/utils/datetime";

/** 「8/5」（门店当地） */
export function shortDay(ts: number): string {
  const [, m, d] = isoDate(ts).split("-").map(Number);
  return `${m}/${d}`;
}

/** 是不是门店当地的今天 */
export function isToday(ts: number): boolean {
  return isoDate(ts) === isoDate(Date.now());
}

/** 「今天 23:59」「8/5 23:59」 */
export function dayAndTime(ts: number, todayText: string): string {
  return `${isToday(ts) ? todayText : shortDay(ts)} ${hourMinute(ts)}`;
}
