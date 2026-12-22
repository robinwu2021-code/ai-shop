"use client";

// 自提分拣（矩阵 P-5.1）：只读，看各自提点当日该分拣什么、缺了几件。
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type { SortingRow } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { DataTable, type Column } from "@/components/ui/data-table";
import { HelpNote } from "@/components/ui/help-note";
import type { FulfillmentCopy } from "./copy";

export function SortingTab({ c }: { c: FulfillmentCopy }) {
  const sorting = useQuery({ queryKey: ["sorting"], queryFn: () => api.listSorting() });

  const sortingColumns: Column<SortingRow>[] = [
    { header: c.colPickup, cell: (r) => r.pickupName },
    { header: c.colSkuNo, cell: (r) => r.skuNo, numeric: true, align: "start" },
    { header: c.colTitle, cell: (r) => r.title },
    { header: c.colSupplier, cell: (r) => r.merchantName },
    { header: c.colQty, cell: (r) => r.qty, numeric: true },
    {
      header: c.colShortQty,
      numeric: true,
      // 缺件直连售后责任判定，0 与非 0 是两种性质，不能都渲染成灰数字
      cell: (r) => (r.shortQty > 0 ? <Badge tone="danger">{r.shortQty}</Badge> : <span className="text-muted-foreground">0</span>),
    },
  ];

  return (
    <>
      <HelpNote className="mb-3">{c.sortingNotice}</HelpNote>
      <DataTable
        columns={sortingColumns}
        rows={sorting.data?.records}
        loading={sorting.isLoading}
        error={sorting.error}
        onRetry={() => sorting.refetch()}
        rowKey={(r) => `${r.pickupNo}-${r.skuNo}`}
        empty={c.emptySorting}
      />
    </>
  );
}
