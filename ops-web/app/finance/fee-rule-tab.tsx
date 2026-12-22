"use client";

// 费率（后端 stl_fee_rule）。
//
// 这一块此前是**纯 mock**：契约是一维（只按流量来源）、单值、原地改，
// 而后端从未实现过它 —— 守卫清单里 `fee-rule` 一直挂在「整域未开工」。
// 现在后端落地的形状不同，页面跟着改成真实形状：
//
//   · **二维**：经营模式 × 流量来源。两者正交，只按经营模式分档，
//     等哪天要给自营也区分客流就得改表结构，而费率表最不该改结构。
//   · **只增不改**：调费率是插一个新版本，旧版本永久保留。原地改只能回答
//     「现在是多少」，而真正会被问到的是「上个月那批单当时按什么费率算的」。
//
// 所以这个页面没有「保存」，只有「新增版本」，外加一张历史表。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { fmtTime } from "@/lib/utils";
import type { FeeRuleVersion } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { ConfigCard } from "@/components/ui/config-card";
import { DataTable, type Column } from "@/components/ui/data-table";
import { HelpNote } from "@/components/ui/help-note";
import { Toolbar } from "@/components/ui/toolbar";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { FeeRuleDialog, FEE_MODES, FEE_SOURCES, feeLabels, pct } from "./fee-rule-dialog";
import type { FinanceCopy } from "./copy";

export function FeeRuleTab({ c, canEdit }: { c: FinanceCopy; canEdit: boolean }) {
  const rules = useQuery({ queryKey: ["fee-rules"], queryFn: () => api.listFeeRules() });
  const effective = useQuery({ queryKey: ["fee-rates-now"], queryFn: () => api.effectiveFeeRates() });

  const [adding, setAdding] = useState(false);

  const { modes: modeLabel, sources: sourceLabel } = feeLabels(c);

  const columns: Column<FeeRuleVersion>[] = [
    { header: c.frColMode, cell: (r) => modeLabel[r.businessMode] },
    { header: c.frColSource, cell: (r) => sourceLabel[r.trafficSource] },
    { header: c.frColRate, cell: (r) => pct(r.rateBp), numeric: true },
    {
      header: c.frColEffectiveFrom,
      // 0 = 初始版本（「自古以来」），显示时间戳没有意义
      cell: (r) => (r.effectiveFrom === 0 ? c.frInitial : fmtTime(new Date(r.effectiveFrom).toISOString())),
    },
    {
      header: c.frColState,
      cell: (r) =>
        r.enabled !== 1 ? <Badge tone="muted">{c.frDisabled}</Badge>
          : r.effectiveFrom > Date.now() ? <Badge tone="warning">{c.frScheduled}</Badge>
            : <Badge tone="success">{c.frActive}</Badge>,
    },
    { header: c.frColRemark, cell: (r) => r.remark ?? "—" },
  ];

  return (
    <div className="space-y-4">
      {!canEdit && (
        <ReadOnlyNotice what={c.rateReadOnlyWhat} perm="finance:rate:update" note={c.rateReadOnlyNote} />
      )}

      <HelpNote>{c.frNotice}</HelpNote>

      <ConfigCard title={c.frEffectiveTitle}>
        <div className="grid grid-cols-2 gap-3">
          {FEE_MODES.flatMap((m) =>
            FEE_SOURCES.map((s) => (
              <div key={`${m}|${s}`} className="rounded-card border p-3">
                <div className="txt-caption text-muted-foreground">
                  {modeLabel[m]} · {sourceLabel[s]}
                </div>
                <div className="txt-title">
                  {pct(effective.data?.[`${m}|${s}`] ?? 0)}
                </div>
              </div>
            )),
          )}
        </div>
        <p className="txt-caption text-muted-foreground mt-3">{c.frEffectiveHint}</p>
      </ConfigCard>

      <div>
        <Toolbar onAdd={canEdit ? () => setAdding(true) : undefined} addLabel={c.frAdd}>
          <span className="txt-strong">{fill(c.frHistoryTitle, { n: rules.data?.length ?? 0 })}</span>
        </Toolbar>
        <DataTable columns={columns} rows={rules.data ?? []} rowKey={(r) => r.ruleNo} loading={rules.isLoading} error={rules.error} onRetry={() => rules.refetch()}
                   empty={c.frHistoryEmpty} />
      </div>

      {adding && <FeeRuleDialog c={c} onClose={() => setAdding(false)} />}
    </div>
  );
}
