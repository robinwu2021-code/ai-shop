"use client";

// 触达概览：各商家近 30 天的触达健康度，只查不改。
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type { ReachStat } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Notice } from "@/components/ui/notice";
import type { MembersCopy } from "./copy";
import { LevelPolicyCard } from "./level-policy-card";

export function ReachTab({ c }: { c: MembersCopy }) {
  const reach = useQuery({ queryKey: ["ops-reach-stats"], queryFn: () => api.listReachStats(30) });

  const columns: Column<ReachStat>[] = [
    { header: c.colEntity, cell: (r) => r.entityName },
    { header: c.colMembers, cell: (r) => r.members },
    // 只有个数，没有标签名与人群条件（AC-15）：运营找商家谈话用不到那些
    { header: c.colTagCount, cell: (r) => r.tagCount },
    { header: c.colSegmentCount, cell: (r) => r.segmentCount },
    { header: c.colTasks, cell: (r) => r.tasks },
    { header: c.colSent, cell: (r) => r.sent },
    { header: c.colSkipRate,
      // 跳过率高 = 在反复给同一批人发、被频次闸拦下
      cell: (r) => (r.skipRate >= 30
        ? <Badge tone="warning">{r.skipRate}%</Badge>
        : <span>{r.skipRate}%</span>) },
    { header: c.colOptOut, cell: (r) => r.optOut },
    { header: c.colOptOutRate,
      // 退订率高的要显眼：这一列是这条线唯一的健康指标
      cell: (r) => (r.optOutRate >= 10
        ? <Badge tone="danger">{r.optOutRate}%</Badge>
        : <span>{r.optOutRate}%</span>) },
  ];

  return (
    <div className="space-y-3">
      <LevelPolicyCard c={c} />
      <Notice>{c.reachHint}</Notice>
      <DataTable columns={columns} rows={reach.data ?? []} rowKey={(r) => r.entityNo} empty={c.emptyReach}
        loading={reach.isLoading} error={reach.error} onRetry={() => reach.refetch()} />
    </div>
  );
}
