"use client";
// 客户域几张只读列表共用的小件：分页接线、状态文案、门店列。
import Link from "next/link";
import type { usePaging } from "@/lib/use-paging";
import type { Column } from "@/components/ui/data-table";
import type { CustomerStore } from "@/lib/api/contracts/customer";
import type { CustomersCopy } from "./copy";

export function pagingProps(p:ReturnType<typeof usePaging>){return {page:p.page,size:p.size,onPage:p.setPage,onSize:p.setSize};}
export function statusText(c: CustomersCopy, s: string) { return s === "ACTIVE" ? c.statusActive : s === "INACTIVE" ? c.statusInactive : s; }
export function storeCols(c:CustomersCopy,canRead:boolean):Column<CustomerStore>[] {return [
  {header:c.storeName,cell:r=>canRead?<Link className="focus-ring underline" href={`/customers?tab=stores&merchantNo=${encodeURIComponent(r.entityNo)}`}>{r.name??r.storeNo}</Link>:r.name??r.storeNo},
  {header:c.storeNo,cell:r=>r.storeNo},{header:c.entity,cell:r=>r.entityNo},{header:c.brand,cell:r=>r.brandName??r.brandNo??c.missing},
];}
