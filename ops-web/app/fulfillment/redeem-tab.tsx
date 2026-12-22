"use client";

// 核销监控（矩阵 P-5.1）：只读。真正的核销动作在 B 端核销台（B-10.2）。
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type { RedeemStat } from "@/lib/types";
import { DataTable, type Column } from "@/components/ui/data-table";
import { StatRow, StatCard } from "@/components/ui/misc";
import { Progress } from "@/components/ui/progress";
import type { FulfillmentCopy } from "./copy";

export function RedeemTab({ c }: { c: FulfillmentCopy }) {
  const redeem = useQuery({ queryKey: ["redeem"], queryFn: () => api.listRedeemStats() });

  const redeemColumns: Column<RedeemStat>[] = [
    { header: c.colPickup, cell: (r) => r.pickupName },
    { header: c.colCommunity, cell: (r) => r.communityName },
    { header: c.colPending, cell: (r) => r.pending, numeric: true },
    { header: c.colRedeemed, cell: (r) => r.redeemed, numeric: true },
    {
      header: c.colOverdue,
      numeric: true,
      cell: (r) => (r.overdue > 0 ? <span className="text-[var(--destructive)]">{r.overdue}</span> : 0),
    },
    {
      header: c.colRate,
      width: "12rem",
      // 这一格是「进度条 + 百分比」的组合件，不是一个数。显式 start：
      // 右对齐会把进度条推到列尾，几行之间的条首对不齐，反而读不出高低
      align: "start",
      cell: (r) => (
        <div className="flex items-center gap-2">
          <Progress value={Math.round(r.rate * 100)} total={100} showText={false} className="w-24" />
          <span className="tabular-nums text-muted-foreground">{Math.round(r.rate * 100)}%</span>
        </div>
      ),
    },
  ];

  const totalPending = (redeem.data?.records ?? []).reduce((n, r) => n + r.pending, 0);
  const totalOverdue = (redeem.data?.records ?? []).reduce((n, r) => n + r.overdue, 0);

  return (
    <>
      <StatRow>
        <StatCard label={c.kpiPending} value={totalPending} sub={c.kpiPendingSub} />
        <StatCard label={c.kpiOverdue} value={totalOverdue} sub={totalOverdue > 0 ? c.kpiOverdueSub : c.kpiOverdueNone} tone={totalOverdue > 0 ? "down" : undefined} />
        <StatCard label={c.kpiPickups} value={(redeem.data?.records ?? []).length} />
      </StatRow>
      <DataTable
        columns={redeemColumns}
        rows={redeem.data?.records}
        loading={redeem.isLoading}
        error={redeem.error}
        onRetry={() => redeem.refetch()}
        rowKey={(r) => r.pickupNo}
        empty={c.emptyRedeem}
      />
    </>
  );
}
