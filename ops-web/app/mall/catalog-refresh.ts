"use client";

import { useQueryClient } from "@tanstack/react-query";

const CATALOG_KEYS = [["mall-catalog"], ["mall-types"], ["mall-ends"], ["mall-plan-defs"]] as const;

/** 三张目录表互相引用，改任何一张都要一起刷新 */
export function useInvalidateCatalog() {
  const qc = useQueryClient();
  return () => CATALOG_KEYS.forEach((k) => qc.invalidateQueries({ queryKey: [...k] }));
}
