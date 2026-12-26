/**
 * 日期时间显示。时间戳一律是 UTC 毫秒，按调用方给的固定偏移（分钟，东八区 = 480）取字段，
 * 不读机器时区。小程序没有可靠的时区数据，所以用偏移而不用时区名；有夏令时的市场不能用固定偏移。
 */

function pad(n: number): string {
  return String(n).padStart(2, "0");
}

/** 把时间戳挪到目标时区，之后只用 getUTC* 取字段 */
function shifted(ts: number, offsetMinutes: number): Date {
  return new Date(ts + offsetMinutes * 60_000);
}

/** 「2026-08-05」 */
export function dayAt(ts: number, offsetMinutes: number): string {
  const d = shifted(ts, offsetMinutes);
  return `${d.getUTCFullYear()}-${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())}`;
}

/** 「08-05」 */
export function monthDayAt(ts: number, offsetMinutes: number): string {
  const d = shifted(ts, offsetMinutes);
  return `${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())}`;
}

/** 「14:30」 */
export function hourMinuteAt(ts: number, offsetMinutes: number): string {
  const d = shifted(ts, offsetMinutes);
  return `${pad(d.getUTCHours())}:${pad(d.getUTCMinutes())}`;
}

/** 「2026-08-05 14:30」 */
export function dateTimeAt(ts: number, offsetMinutes: number): string {
  return `${dayAt(ts, offsetMinutes)} ${hourMinuteAt(ts, offsetMinutes)}`;
}

/** 目标时区里 `ts` 当天（可加减天数）某个钟点的时间戳 */
export function timeOnDayAt(ts: number, offsetMinutes: number, hhmm: string, dayOffset = 0): number {
  const [h = 0, m = 0] = hhmm.split(":").map(Number);
  const d = shifted(ts, offsetMinutes);
  return Date.UTC(d.getUTCFullYear(), d.getUTCMonth(), d.getUTCDate() + dayOffset, h, m) - offsetMinutes * 60_000;
}

/** 目标时区里 `ts` 当天最后一毫秒的时间戳 */
export function endOfDayAt(ts: number, offsetMinutes: number): number {
  return timeOnDayAt(ts, offsetMinutes, "00:00", 1) - 1;
}

/** 目标时区里某天某个钟点（「HH:mm」或「HH:mm:ss」）的时间戳，日期框与时间框提交时用 */
export function timestampOf(day: string, clock: string, offsetMinutes: number): number {
  const [y = 0, mo = 1, d = 1] = day.split("-").map(Number);
  const [h = 0, m = 0, s = 0] = clock.split(":").map(Number);
  return Date.UTC(y, mo - 1, d, h, m, s) - offsetMinutes * 60_000;
}

/** 与后端 sys_market 的 time_zone 一致。US 不在 sys_market 里，也有夏令时，不能进这张表 */
const MARKET_ZONES: Record<string, string> = {
  CN: "Asia/Shanghai", TW: "Asia/Taipei", HK: "Asia/Hong_Kong", SG: "Asia/Singapore", AE: "Asia/Dubai", SA: "Asia/Riyadh",
};

/** 全年偏移不变的时区（分钟） */
const FIXED_OFFSETS: Record<string, number> = {
  UTC: 0, "Etc/UTC": 0, "Asia/Shanghai": 480, "Asia/Taipei": 480, "Asia/Hong_Kong": 480, "Asia/Singapore": 480,
  "Asia/Dubai": 240, "Asia/Riyadh": 180,
};

function lookup<T>(table: Record<string, T>, key: string | null | undefined): T | null {
  return key && Object.prototype.hasOwnProperty.call(table, key) ? table[key]! : null;
}

/** 市场码 → 时区名；不认识给 null，不猜 */
export function zoneOfMarket(market: string | null | undefined): string | null {
  return lookup(MARKET_ZONES, market);
}

/** 时区名 → 固定偏移；不认识或有夏令时给 null，不猜 */
export function offsetOfZone(zone: string | null | undefined): number | null {
  return lookup(FIXED_OFFSETS, zone);
}

/**
 * 几家店共同的偏移。一个时刻要同时表示各家店的当地钟点（一次结算只提交一个预约时间）时用。
 * 有一家不知道就给 null；都知道但不同给 "MIXED"。
 */
export function commonOffset(zones: (string | null | undefined)[]): number | "MIXED" | null {
  const offsets = zones.map(offsetOfZone);
  if (!offsets.length || offsets.includes(null)) return null;
  return offsets.every((o) => o === offsets[0]) ? offsets[0]! : "MIXED";
}

/** 从目标时区的今天起 `days` 天，每天这几个整点的时间戳；到点和过点的不给 */
export function hoursAhead(now: number, offsetMinutes: number, days: number, hours: readonly number[]): number[] {
  return Array.from({ length: days }, (_, d) => hours.map((h) => timeOnDayAt(now, offsetMinutes, `${h}:00`, d)))
    .flat().filter((at) => at > now);
}

/** 剩余毫秒 → 「02:15:30」；到点或过点给「00:00:00」 */
export function countdown(ms: number): string {
  if (ms <= 0) return "00:00:00";
  const s = Math.floor(ms / 1000);
  return `${pad(Math.floor(s / 3600))}:${pad(Math.floor((s % 3600) / 60))}:${pad(s % 60)}`;
}

/** 列表用的短倒计时：满 1 小时给「时:分」，不足给「分:秒」。带秒会把卡片价格行挤折行 */
export function countdownShort(ms: number): string {
  if (ms <= 0) return "00:00";
  const s = Math.floor(ms / 1000);
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  return h > 0 ? `${pad(h)}:${pad(m)}` : `${pad(m)}:${pad(s % 60)}`;
}

/*
 * 下面几个收后端的 LocalDateTime（`2026-08-26T14:22:33`，不带时区）。只切字符串：
 * 用 new Date() 解析会按设备时区解读，同一笔在不同设备上差几个小时。
 */

/** → 「2026-08-26 14:22」；没有值给空串 */
export function wallDateTime(text: string | null | undefined): string {
  return (text ?? "").replace("T", " ").slice(0, 16);
}

/** → 「08-26 14:22」；没有值或不含时分给空串 */
export function wallMonthDayTime(text: string | null | undefined): string {
  return text && text.length >= 16 ? wallDateTime(text).slice(5) : "";
}

/** → 「2026-08-26」 */
export function wallDay(text: string): string {
  return text.slice(0, 10);
}

/** 「2026-08-26」→「08-26」 */
export function wallMonthDay(day: string): string {
  return day.slice(5);
}

/** → 「14:22」 */
export function wallTime(text: string): string {
  return text.slice(11, 16);
}
