/** 关店前置检查没过时后端带回的清单（错误码 70111 的 data） */
export interface StoreCloseBlocker {
  type: "OPEN_ORDERS" | "OPEN_AFTER_SALES" | string;
  count: number;
}

export function closeBlockersOf(data: unknown): StoreCloseBlocker[] {
  const list = (data as { blockers?: unknown } | null | undefined)?.blockers;
  return Array.isArray(list)
    ? list.filter((b): b is StoreCloseBlocker => !!b && typeof (b as StoreCloseBlocker).type === "string")
    : [];
}
