"use client";

// 地区配置：一张市场表。改汇率与启停是两件事，各走各的入口 ——
// 此前汇率是行内输入框，拨一下启用开关会把旁边没保存的汇率一起提交。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { BASE_CURRENCY, type MarketConfig } from "@/lib/types";
import { fill } from "@/lib/use-copy";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FormDialog } from "@/components/ui/form-dialog";
import { HelpNote } from "@/components/ui/help-note";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { SmsRouteCard } from "./sms-route-card";
import type { SystemCopy } from "./copy";

export function MarketTab({ c, canParam }: { c: SystemCopy; canParam: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const [editing, setEditing] = useState<{ market: MarketConfig; rate: string } | null>(null);
  const markets = useQuery({ queryKey: ["markets"], queryFn: () => api.listMarkets() });
  const save = useMutation({
    mutationFn: (v: { code: string; rate: number; enabled: boolean }) => api.saveMarketRate(v.code, v.rate, v.enabled),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["markets"] });
      setEditing(null);
      notify.success(c.toastMarketSaved);
    },
  });
  const toggle = (m: MarketConfig) => void confirm({
    title: fill(m.enabled ? c.disableTitle : c.enableTitle, { name: m.name }), desc: c.marketToggleDesc, danger: m.enabled,
    action: () => save.mutateAsync({ code: m.code, rate: m.rate, enabled: !m.enabled }),
  });

  const columns: Column<MarketConfig>[] = [
    { header: c.colMarket, cell: (m) => `${m.name}（${m.code}）` },
    { header: c.colCurrency, cell: (m) => m.currency },
    { header: c.colTimezone, cell: (m) => m.timezone },
    {
      header: c.colRate,
      numeric: true,
      // 基准货币的汇率是整套换算的原点，锁死而不是让人改了再报错
      cell: (m) => (m.currency === BASE_CURRENCY ? (
        <span className="flex items-center justify-end gap-2">
          <span className="tabular-nums">1</span>
          <Badge tone="info">{c.baseCurrencyBadge}</Badge>
        </span>
      ) : m.rate),
    },
    { header: c.colEnabled, cell: (m) => <Badge tone={m.enabled ? "success" : "muted"}>{m.enabled ? c.stateOn : c.stateOff}</Badge> },
    ...(canParam ? [{
      header: c.colActions,
      cell: (m: MarketConfig) => (
        <div className="flex items-center gap-2">
          {m.currency !== BASE_CURRENCY && (
            <Button size="sm" variant="ghost" onClick={() => setEditing({ market: m, rate: String(m.rate) })}>{c.actEditRate}</Button>
          )}
          <RowActions actions={[{ label: m.enabled ? c.actDisable : c.actEnable, danger: m.enabled, onSelect: () => toggle(m) }]} />
        </div>
      ),
    }] : []),
  ];

  return (
    <>
      <HelpNote className="mb-3">
        {c.marketNotice}
        {fill(c.baseCurrencyNotice, { cur: BASE_CURRENCY })}
      </HelpNote>
      <DataTable
        columns={columns} rows={markets.data} loading={markets.isLoading}
        error={markets.error} onRetry={() => markets.refetch()}
        rowKey={(m) => m.code}
        empty={c.marketEmpty}
      />
      <SmsRouteCard c={c} />

      {editing && (
        <FormDialog
          open title={c.actEditRate} desc={`${editing.market.name} · ${editing.market.currency}`} onClose={() => setEditing(null)}
          submitText={c.btnSaveRate} submitting={save.isPending} disabled={!(Number(editing.rate) > 0)}
          onSubmit={() => save.mutate({ code: editing.market.code, rate: Number(editing.rate), enabled: editing.market.enabled })}
        >
          <div className="space-y-1">
            <Label htmlFor="mk-rate" required>{c.colRate}</Label>
            <Input id="mk-rate" className="w-full" inputMode="decimal" value={editing.rate}
              onChange={(e) => { const rate = e.target.value; setEditing((p) => p && { ...p, rate }); }} />
          </div>
        </FormDialog>
      )}
      {dialog}
    </>
  );
}
