"use client";

import { useQueryClient } from "@tanstack/react-query";

/** 账号与角色互相引用（账号数、角色名），任何一处写动作都要把三份列表一起刷新 */
export function useIamRefresh() {
  const qc = useQueryClient();
  return () => {
    qc.invalidateQueries({ queryKey: ["staffs"] });
    qc.invalidateQueries({ queryKey: ["roles"] });
    qc.invalidateQueries({ queryKey: ["audit-logs"] });
  };
}
