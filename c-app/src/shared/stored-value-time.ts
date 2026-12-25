import { dateTimeAt, offsetOfZone } from "@ai-shop/core/datetime";
import { currentOffset, datetime } from "@shared/utils/datetime";
const pad = (value: number) => String(value).padStart(2, "0");
/** 账单以门店IANA时区展示。无Intl的小程序支持 sys_market 里的固定偏移市场；未知时区明确退回UTC。 */
export function storedValueDateTime(instant: string, zone: string, includeZone = true): string {
  const offset = offsetOfZone(zone);
  if (offset !== null) return `${dateTimeAt(Date.parse(instant), offset)}${includeZone ? ` (${zone})` : ""}`;
  try {
    const formatter = new Intl.DateTimeFormat("en-GB", { timeZone: zone, year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hourCycle: "h23" });
    const parts = Object.fromEntries(formatter.formatToParts(new Date(instant)).map(part => [part.type, part.value]));
    return `${parts.year}-${parts.month}-${parts.day} ${parts.hour}:${parts.minute}${includeZone ? ` (${zone})` : ""}`;
  } catch {
    // 绝不把设备/当前市场时区冒充门店时区。
    return `${dateTimeAt(Date.parse(instant), 0)} (UTC)`;
  }
}
/** 目录API没有门店时区，以用户当前市场时区展示并明确标注偏移。 */
export function storedValueDirectoryTime(instant: string): string {
  const offset = currentOffset(); const absolute = Math.abs(offset);
  return `${datetime(Date.parse(instant))} (UTC${offset < 0 ? "−" : "+"}${pad(Math.floor(absolute / 60))}:${pad(absolute % 60)})`;
}
