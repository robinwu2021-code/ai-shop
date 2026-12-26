import type { Order } from "@shared/types";
import { storedValueDateTime, storedValueDirectoryTime } from "@/shared/stored-value-time";

/** 订单里的预约时间，按这一单门店的时区。旧数据没有时区就按 App 市场显示并标注偏移，不让人误读 */
export function appointmentTime(order: Order): string {
  const at = new Date(order.appointmentAt!).toISOString();
  // 用主单号打开的单店单，门店在子单上
  const zone = (order.store ?? order.subOrders?.[0]?.store)?.timeZone;
  return zone ? storedValueDateTime(at, zone, false) : storedValueDirectoryTime(at);
}
