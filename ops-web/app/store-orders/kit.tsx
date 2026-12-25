"use client";

// 三个页签共用的小件：取值徽标、本地筛选与翻页（终端收款、异常收款两个接口不翻页，一次给最近的一批）。
import { useMemo, useState } from "react";
import { Badge, type BadgeTone } from "@/components/ui/badge";
import { usePaging } from "@/lib/use-paging";
import { labelOf, type StoreOrdersCopy } from "./copy";

const TONES: Record<string, BadgeTone> = {
  PAID: "success", SUCCEEDED: "success", RETURNED: "success", PLATFORM_PAID: "success",
  UNPAID: "warning", PENDING: "warning", EXCEPTION: "danger", FAILED: "danger",
  PARTIAL_REFUNDED: "info", REFUNDED: "info", PROCESSING: "info", PREPARED: "info", PREPARING: "info",
  DUPLICATE: "danger", AMOUNT_MISMATCH: "warning", LATE: "info",
  DONE: "success", DOING: "info", BLOCKED: "danger",
};

/** 取值徽标：文案取 `前缀_取值`，没登记的取值灰底、带「其他」前缀显示原值 */
export function ValueBadge({ c, prefix, value }: { c: StoreOrdersCopy; prefix: string; value?: string | null }) {
  if (!value) return <>{c.none}</>;
  return <Badge tone={TONES[value] ?? "muted"}>{labelOf(c, prefix, value)}</Badge>;
}

/** 在已取回的一批里按关键字筛、按页切。`text` 给出一行里参与匹配的字段 */
export function useLocalList<T>(rows: T[] | undefined, text: (row: T) => (string | null | undefined)[]) {
  const [keyword, setKeywordState] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const setKeyword = (v: string) => { setKeywordState(v); setPage(1); };
  const hit = useMemo(() => {
    const k = keyword.trim().toLowerCase();
    if (!rows || !k) return rows;
    return rows.filter((r) => text(r).some((v) => v?.toLowerCase().includes(k)));
    // text 是调用处的内联函数，不进依赖
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [rows, keyword]);
  const records = hit?.slice((page - 1) * size, page * size);
  return { keyword, setKeyword, page, setPage, size, setSize, records, total: hit?.length ?? 0 };
}
