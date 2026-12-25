// 时区感知的时间格式化。
//
// 时间戳一律 UTC 毫秒在内部流转，只在展示层按「市场时区」渲染（商家端是当前门店所在市场）。
// 用固定 UTC 偏移而非 IANA 时区：小程序没有可靠的 tz 数据库，而目标市场
// （中国 +8 / 海湾 +4）均无夏令时，固定偏移是准确的。
// ⚠️ 进入有夏令时的市场（欧美）时必须换成带 tz 数据的方案 —— 见 TDD 风险表。
import { dateTimeAt, dayAt, endOfDayAt, hourMinuteAt, monthDayAt, timeOnDayAt, timestampOf } from "@ai-shop/core/datetime";
import { DEFAULT_MARKET, MARKETS } from "@shared/utils/constants";

const defaultOffset =
  MARKETS.find((m) => m.id === DEFAULT_MARKET)?.utcOffsetMinutes ?? 8 * 60;

let offsetMinutes = defaultOffset;

export function setCurrentOffset(minutes: number): void {
  offsetMinutes = minutes;
}

/**
 * 当前门店的偏移从哪来。有门店的端（商家端）登记，给得出就优先于上面的市场设置 ——
 * 市场设置是本机选的，与正在看的门店无关。传函数而不是数值，页面渲染时能跟着换店刷新。
 */
let storeOffset: () => number | null = () => null;

export function setStoreOffsetSource(source: () => number | null): void {
  storeOffset = source;
}

export function currentOffset(): number {
  return storeOffset() ?? offsetMinutes;
}

/** 日期框、时间框里填的门店当地时间 → 时间戳 */
export function localTimestamp(day: string, clock: string): number {
  return timestampOf(day, clock, currentOffset());
}

/** 「2026-08-05 14:30」（市场时区） */
export function datetime(ts: number): string {
  return dateTimeAt(ts, currentOffset());
}

/** 「08-05」（市场时区） */
export function monthDay(ts: number): string {
  return monthDayAt(ts, currentOffset());
}

/** 「14:30」（市场时区） */
export function hourMinute(ts: number): string {
  return hourMinuteAt(ts, currentOffset());
}

/** 「2026-08-05」（市场时区），用于预约日期比对 */
export function isoDate(ts: number): string {
  return dayAt(ts, currentOffset());
}

/**
 * 市场时区的「今天某个钟点」对应的 UTC 时间戳。
 * 生鲜截单时间是市场本地的 21:00 —— 不做这个换算，海外用户看到的截单时刻会是错的。
 */
export function todayAtLocal(hhmm: string, dayOffset = 0): number {
  return timeOnDayAt(Date.now(), currentOffset(), hhmm, dayOffset);
}

/**
 * 账户积分到期时刻：最近一次积分变动 + 无活动期。
 *
 * **不是按批次算的**。批次级到期（每笔各一个日子）在 V30 废除了 ——
 * 那需要在每条 EARN 行上维护 `remaining` 与 `expire_at`，而它们唯一的读者
 * 就是过期任务本身。账户级之后这两列连同 FIFO 取批次一起删掉了。
 *
 * 取**市场本地时区**的当天 23:59:59，不是精确到毫秒的时刻 ——
 * 用毫秒的话用户会在某个随机的下午 3 点 07 分眼看着积分消失，
 * 而界面上写的是「12 月 31 日到期」。
 *
 * @param lastActiveAt 最近一次积分变动（UTC 毫秒）
 * @param inactiveDays 无活动多久清零
 */
export function pointsExpireAt(lastActiveAt: number, inactiveDays: number): number {
  return endOfDayAt(lastActiveAt + inactiveDays * 86_400_000, currentOffset());
}
