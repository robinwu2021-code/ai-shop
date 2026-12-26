import { api } from "@/api";
import type { StockBalance } from "@shared/types";

/** 进销存列表接口一次最多给 100 行，没有下一页（除台账）。给满了就当作后面还有 */
export const STOCK_LIST_MAX = 100;

export interface StockPick {
  rows: StockBalance[];
  /** 后面还有没列出来的 —— 界面上要说，不能让人以为这就是全部 */
  limited: boolean;
}

/** 挑货：后端按名称 / 规格搜。`keep` 是这一页自己的门槛（如只要有货的） */
export async function searchPickable(
  q = "", keep: (b: StockBalance) => boolean = () => true,
): Promise<StockPick> {
  const all = await api.mStockPickable({ q: q || undefined, size: STOCK_LIST_MAX });
  return { rows: all.filter(keep), limited: all.length >= STOCK_LIST_MAX };
}
