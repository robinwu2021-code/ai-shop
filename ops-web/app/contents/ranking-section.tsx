"use client";

// 榜单列表：增、改在 RankDrawer，上下线在行上。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { fmtTime } from "@/lib/utils";
import { MAX_RANKING_SIZE } from "@/lib/constants";
import type { Ranking } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { DataTable, type Column } from "@/components/ui/data-table";
import { HelpNote } from "@/components/ui/help-note";
import { Toolbar } from "@/components/ui/toolbar";
import { RankDrawer, rankKindLabels } from "./rank-drawer";
import type { ContentsCopy } from "./copy";

export function RankingSection({ c, canEdit }: { c: ContentsCopy; canEdit: boolean }) {
  const qc = useQueryClient();
  const kindLabel = rankKindLabels(c);
  /** null = 没开抽屉；ranking 为 null = 新建 */
  const [editing, setEditing] = useState<{ ranking: Ranking | null } | null>(null);
  const rankings = useQuery({ queryKey: ["rankings"], queryFn: () => api.listRankings() });
  const toggleRank = useMutation({
    mutationFn: (v: { rankNo: string; enabled: boolean }) => api.setRankingEnabled(v.rankNo, v.enabled),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["rankings"] }); notify.success(c.toastRankToggled); },
  });

  const columns: Column<Ranking>[] = [
    { header: c.colRankName, cell: (r) => r.name },
    { header: c.colRankKind, cell: (r) => <Badge tone={r.kind === "MANUAL" ? "warning" : "info"}>{kindLabel[r.kind]}</Badge> },
    { header: c.colRankSize, cell: (r) => fill(c.topN, { n: r.size }), numeric: true },
    {
      header: c.colManualSkus,
      cell: (r) =>
        r.kind === "MANUAL"
          ? fill(c.pickedSkus, { n: r.manualSkus.length })
          : <span className="text-muted-foreground">{c.autoComputed}</span>,
    },
    {
      header: c.colRankStatus,
      cell: (r) => (r.enabled ? <Badge tone="success">{c.rankOn}</Badge> : <span className="text-muted-foreground">{c.rankOff}</span>),
    },
    { header: c.colUpdatedAt, cell: (r) => `${fmtTime(r.updatedAt)} · ${r.updatedBy}` },
    {
      header: c.colActions,
      cell: (r) => canEdit && (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setEditing({ ranking: r })}>{c.actionEditRank}</Button>
          <Button size="sm" variant="ghost" onClick={() => toggleRank.mutate({ rankNo: r.rankNo, enabled: !r.enabled })}>
            {r.enabled ? c.actionRankOff : c.actionRankOn}
          </Button>
        </div>
      ),
    },
  ];

  return (
    <>
      <HelpNote className="mb-3">{fill(c.rankNotice, { n: MAX_RANKING_SIZE })}</HelpNote>
      <Toolbar onAdd={() => setEditing({ ranking: null })} addLabel={c.actionNewRank} canAdd={canEdit} />
      <DataTable
        columns={columns} rows={rankings.data} loading={rankings.isLoading}
        error={rankings.error} onRetry={() => rankings.refetch()}
        rowKey={(r) => r.rankNo}
        empty={c.emptyRank}
      />
      {editing && <RankDrawer c={c} ranking={editing.ranking} onClose={() => setEditing(null)} />}
    </>
  );
}
