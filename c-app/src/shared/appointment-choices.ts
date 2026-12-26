/** 预约能选哪些时刻。商品详情与确认订单共用；日期与钟点都是门店当地的 */
import { api } from "@/api";
import { hoursAhead, timeOnDayAt } from "@ai-shop/core/datetime";
import { TRADE_RULES } from "@shared/utils/constants";
import type { StoreSchedule } from "@shared/types";

/** 门店没开排期时每天给的整点。师傅有没有空由商家线下确认 */
const FREE_HOURS = [9, 11, 14, 16, 18];

export interface AppointmentChoice {
  at: number;
  /** 下面三项只有门店开了排期才有 */
  slotNo?: string;
  endAt?: number;
  left?: number;
}

/** 门店从现在到第 `appointmentWindowDays` 天结束的排期 */
export function loadSchedule(storeNo: string, offsetMinutes: number): Promise<StoreSchedule> {
  const now = Date.now();
  return api.appointmentSlots(storeNo, now, timeOnDayAt(now, offsetMinutes, "00:00", TRADE_RULES.appointmentWindowDays));
}

/** 开了排期只能从时段里挑（可能一个都没有）；没开就是每天几个整点 */
export function choicesOf(schedule: StoreSchedule, offsetMinutes: number, now: number): AppointmentChoice[] {
  if (!schedule.scheduled) {
    return hoursAhead(now, offsetMinutes, TRADE_RULES.appointmentWindowDays, FREE_HOURS).map((at) => ({ at }));
  }
  return schedule.slots.filter((s) => s.startAt > now)
    .map((s) => ({ at: s.startAt, slotNo: s.slotNo, endAt: s.endAt, left: s.remaining }));
}

export function sameChoice(a: AppointmentChoice, b: AppointmentChoice | undefined): boolean {
  return !!b && a.at === b.at && a.slotNo === b.slotNo;
}
