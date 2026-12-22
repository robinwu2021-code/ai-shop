"use client";

// 临时点（矩阵 P-2.2）：承接过于频繁的邻里自提点，人工复核后暂停接单。
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { NEIGHBOR_RISK_ACCEPT_COUNT } from "@/lib/constants";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import type { PickupPoint } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { type Column } from "@/components/ui/data-table";
import { IdCell } from "@/components/ui/misc";
import { Notice } from "@/components/ui/notice";
import { PagedTable } from "@/components/ui/paged-table";
import type { CommunityCopy } from "./copy";

export function NeighborTab({ c: cp, canEdit }: { c: CommunityCopy; canEdit: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const { page, setPage, size, setSize } = usePaging();
  const riskyQ = { page, size };
  const risky = useQuery({
    queryKey: ["pickups", "risky", riskyQ],
    queryFn: () => api.listRiskyNeighborPickups(riskyQ),
  });

  const pause = (p: PickupPoint) => void confirm({
    title: fill(cp.confirmPauseTitle, { name: p.name }), desc: cp.confirmPauseDesc,
    danger: true, confirmText: cp.btnPauseIntake,
    action: async () => {
      await api.setPickupStatus(p.pickupNo, "SUSPENDED");
      qc.invalidateQueries({ queryKey: ["pickups"] });
      qc.invalidateQueries({ queryKey: ["communities"] });
      notify.success(cp.toastPickupStatus);
    },
  });

  const riskyColumns: Column<PickupPoint>[] = [
    { header: cp.colPickupNo, cell: (p) => <IdCell value={p.pickupNo} />, numeric: true, align: "start" },
    { header: cp.colName, cell: (p) => p.name },
    { header: cp.colCommunity, cell: (p) => p.communityName },
    {
      header: cp.col30dAccept,
      numeric: true,
      cell: (p) => (
        <span className="inline-flex items-center gap-2">
          {p.acceptCount30d}
          <Badge tone="warning">{cp.suspectPro}</Badge>
        </span>
      ),
    },
    { header: cp.colFiledAt, cell: (p) => fmtTime(p.createdAt) },
    {
      header: cp.colActions,
      cell: (p) =>
        // 这一页只有这一个动作，所以留在行内；点了先确认
        canEdit ? (
          <Button size="sm" variant="ghost" onClick={() => pause(p)}>{cp.btnPauseIntake}</Button>
        ) : <span className="text-muted-foreground">-</span>,
    },
  ];

  return (
    <>
      <Notice className="mb-3">{fill(cp.neighborNotice, { n: NEIGHBOR_RISK_ACCEPT_COUNT })}</Notice>
      <PagedTable
        query={risky}
        page={page} size={size} onPage={setPage} onSize={setSize}
        loading={risky.isLoading}
        columns={riskyColumns}
        rowKey={(p) => p.pickupNo}
        empty={fill(cp.emptyNeighbor, { n: NEIGHBOR_RISK_ACCEPT_COUNT })}
      />
      {dialog}
    </>
  );
}
