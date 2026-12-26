// 资质到期日：界面上是一天，库里是毫秒。列表、表单、保存都只走这里，不读浏览器时区。
import { dayAt, timestampOf } from "@ai-shop/core/datetime";

/**
 * 资质接口不带市场，取不到门店时区，所以按最靠东的市场（东八区）读。
 * 库里同一天有两种存法：商家端存的 UTC 零点、本页以前存的浏览器当地零点。
 * 从东八区往西到西十五区，这两种都能读回当初选的那天。
 */
const READ_OFFSET = 480;

/** 到期毫秒 → 「2027-12-31」；没有（长期有效）给空串 */
export function qualificationDay(at: number | null | undefined): string {
  return at == null ? "" : dayAt(at, READ_OFFSET);
}

/** 选的那天 → 到期毫秒，与商家端同一存法（UTC 零点）；没改日子就原样返回库里的值；空 = 长期有效 */
export function qualificationExpiry(day: string, stored?: number | null): number | null {
  if (!day) return null;
  return stored != null && qualificationDay(stored) === day ? stored : timestampOf(day, "00:00", 0);
}

/** 空，或写成 YYYY-MM-DD 且真有这一天 */
export function isQualificationDay(day: string): boolean {
  return !day || (/^\d{4}-\d{2}-\d{2}$/.test(day) && dayAt(timestampOf(day, "00:00", 0), 0) === day);
}
