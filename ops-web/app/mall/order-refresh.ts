"use client";

import * as React from "react";
import { useQueryClient } from "@tanstack/react-query";

/** 资金动作的请求还在路上时，通知订单抽屉不许关 */
export const OfflineReviewLock = React.createContext<(locked: boolean) => void>(() => {});

export function useDrawerLock(locked: boolean) {
  const lock = React.useContext(OfflineReviewLock);
  React.useEffect(() => { if (!locked) return; lock(true); return () => lock(false); }, [locked, lock]);
}

export function useRefreshOrder(storeNo: string, orderNo: string) {
  const qc = useQueryClient();
  return () => {
    qc.invalidateQueries({ queryKey: ["mall-order", storeNo, orderNo] });
    qc.invalidateQueries({ queryKey: ["mall-orders", storeNo] });
    qc.invalidateQueries({ queryKey: ["mall-offline", storeNo, orderNo] });
    qc.invalidateQueries({ queryKey: ["mall-claims-queue"] });
  };
}
