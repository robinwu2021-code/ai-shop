// 截单时间的输入框：按门店时区显示和读回。没改过就把原来的时间戳原样交回去 ——
// 输入框只到分钟，重新换算一遍会丢掉秒，于是「打开再保存」也成了一次改动。
import { datetime, localTimestamp } from "@shared/utils/datetime";

export function cutoffField() {
  let loaded: { text: string; at: number } | null = null;
  return {
    /** 时间戳 → 输入框里的「2026-08-22T18:00」 */
    show(at: number | null | undefined): string {
      loaded = at ? { text: datetime(at).replace(" ", "T"), at } : null;
      return loaded?.text ?? "";
    },
    /** 输入框 → 时间戳；空着是没有填。日期和时间之间空格或 T 都认 */
    read(text: string): number | undefined {
      const value = text.trim();
      if (!value) return undefined;
      if (value === loaded?.text) return loaded.at;
      const [day = "", clock = ""] = value.split(/[T ]+/);
      return localTimestamp(day, clock);
    },
  };
}
