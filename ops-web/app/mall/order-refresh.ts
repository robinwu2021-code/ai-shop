"use client";

import * as React from "react";
import { useQueryClient } from "@tanstack/react-query";

/** 资金动作结果未明时，由弹窗通知订单抽屉不许关 */
export const OfflineReviewLock = React.createContext<(locked: boolean) => void>(() => {});

export function useRefreshOrder(storeNo: string, orderNo: string) {
  const qc = useQueryClient();
  return () => {
    qc.invalidateQueries({ queryKey: ["mall-order", storeNo, orderNo] });
    qc.invalidateQueries({ queryKey: ["mall-orders", storeNo] });
    qc.invalidateQueries({ queryKey: ["mall-offline", storeNo, orderNo] });
    qc.invalidateQueries({ queryKey: ["mall-claims-queue"] });
  };
}
