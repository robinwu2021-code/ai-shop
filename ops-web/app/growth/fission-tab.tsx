"use client";

// 邀请有礼：活动列表 + 行内启停。
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import type { FissionCampaign } from "@/lib/types";
import { DataTable, type Column } from "@/components/ui/data-table";
import { HelpNote } from "@/components/ui/help-note";
import { Switch } from "@/components/ui/switch";
import type { GrowthCopy } from "./copy";

export function FissionTab({ c, canEdit }: { c: GrowthCopy; canEdit: boolean }) {
  const qc = useQueryClient();
  const fissions = useQuery({ queryKey: ["fissions"], queryFn: () => api.listFissionCampaigns({ size: 100 }) });
  const toggle = useMutation({
    mutationFn: (v: { fissionNo: string; enabled: boolean }) => api.setFissionEnabled(v.fissionNo, v.enabled),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["fissions"] }); notify.success(c.toastFissionSaved); },
  });

  const columns: Column<FissionCampaign>[] = [
    { header: c.colFissionNo, cell: (f) => f.fissionNo, numeric: true, align: "start" },
    { header: c.colName, cell: (f) => f.name },
    { header: c.colReward, cell: (f) => fill(c.rewardCoupon, { no: f.couponNo }) },
    { header: c.colInviterGets, cell: (f) => fill(c.coupons, { n: f.inviterCount }), numeric: true },
    { header: c.colInviteeGets, cell: (f) => fill(c.coupons, { n: f.inviteeCount }), numeric: true },
    { header: c.colInvited, cell: (f) => f.invitedCount, numeric: true },
    { header: c.colConverted, cell: (f) => f.convertedCount, numeric: true },
    {
      header: c.colEnabled,
      cell: (f) => (
        <Switch
          checked={f.enabled} disabled={!canEdit} aria-label={fill(c.ariaEnable, { name: f.name })}
          onChange={(v) => toggle.mutate({ fissionNo: f.fissionNo, enabled: v })}
        />
      ),
    },
  ];

  return (
    <>
      <HelpNote className="mb-3">
        {c.fissionNotice}
      </HelpNote>
      <DataTable
        columns={columns} rows={fissions.data?.records} loading={fissions.isLoading}
        error={fissions.error} onRetry={() => fissions.refetch()}
        rowKey={(f) => f.fissionNo}
        empty={c.emptyFission}
      />
    </>
  );
}
