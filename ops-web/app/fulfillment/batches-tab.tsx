"use client";

// 批次配车（矩阵 P-5.1）：到货批次列表 + 把批次推到下一步。
import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import type { ArrivalBatch, BatchStatus } from "@/lib/types";
import { BatchStatusBadge, useBatchStatusMap } from "@/components/status";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { type Column } from "@/components/ui/data-table";
import { FilterSelect } from "@/components/ui/filter-select";
import { IdCell } from "@/components/ui/misc";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { FulfillmentCopy } from "./copy";

/** 批次的下一步：状态机只允许一条路（见 lib/types/fulfillment.ts）。 */
const NEXT_STATUS: Partial<Record<BatchStatus, { to: BatchStatus; labelKey: keyof FulfillmentCopy }>> = {
  PLANNED: { to: "DISPATCHED", labelKey: "nextDispatched" },
  DISPATCHED: { to: "ARRIVED", labelKey: "nextArrived" },
  ARRIVED: { to: "SIGNED", labelKey: "nextSigned" },
};

export function BatchesTab({ c, canDispatch }: { c: FulfillmentCopy; canDispatch: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const { page, setPage, size, setSize } = usePaging();
  const [keyword, setKeyword] = useState("");
  const [status, setStatus] = useState("");
  const batchStatusMap = useBatchStatusMap();

  const batchQ = { keyword, status, page, size };
  const batches = useQuery({
    queryKey: ["batches", batchQ],
    queryFn: () => api.listArrivalBatches(batchQ),
  });

  /** 状态只能往前走，点错没有回头路，所以先确认一次 */
  const advance = (b: ArrivalBatch, to: BatchStatus, label: string) => void confirm({
    title: label, desc: `${b.batchNo} · ${b.pickupName}`, confirmText: label,
    action: async () => {
      const r = await api.setBatchStatus(b.batchNo, to);
      qc.invalidateQueries({ queryKey: ["batches"] });
      // 签收会让这批货进入分拣视图，顺手让分拣页失效，避免运营切过去看到旧数据
      qc.invalidateQueries({ queryKey: ["sorting"] });
      notify.success(fill(c.toastBatchUpdated, { no: r.batchNo }));
    },
  });

  const batchColumns: Column<ArrivalBatch>[] = [
    { header: c.colBatchNo, cell: (b) => <IdCell value={b.batchNo} />, numeric: true, align: "start" },
    { header: c.colPickup, cell: (b) => b.pickupName },
    { header: c.colCommunity, cell: (b) => b.communityName },
    { header: c.colPlanArrive, cell: (b) => fmtTime(b.planArriveAt) },
    { header: c.colVehicle, cell: (b) => b.vehicle },
    { header: c.colItemCount, cell: (b) => b.itemCount, numeric: true },
    // 一个批次混装多家商家的货（按商家拆单的必然结果），分拣时要按这个数预判工作量
    { header: c.colMerchantCount, cell: (b) => b.merchantCount, numeric: true },
    { header: c.colStatus, cell: (b) => <BatchStatusBadge value={b.status} /> },
    {
      header: c.colActions,
      cell: (b) => {
        const next = NEXT_STATUS[b.status];
        if (!next) return <span className="text-muted-foreground">{c.batchDone}</span>;
        if (!canDispatch) return <span className="text-muted-foreground">-</span>;
        return (
          <Button size="sm" variant="ghost" onClick={() => advance(b, next.to, c[next.labelKey])}>
            {c[next.labelKey]}
          </Button>
        );
      },
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchPlaceholder}>
        <FilterSelect aria-label={c.filterStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }} options={batchStatusMap} allLabel={c.filterStatusAll} />
      </Toolbar>
      <PagedTable
        query={batches}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={batches.isLoading}
        columns={batchColumns}
        rowKey={(b) => b.batchNo}
        empty={c.emptyBatches}
      />
      {dialog}
    </>
  );
}
