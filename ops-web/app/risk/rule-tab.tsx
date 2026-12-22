"use client";

// 拦截规则：一类风险一条，只能改不能增删。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fmtTime } from "@/lib/utils";
import type { RiskRule } from "@/lib/types";
import { useRiskTypeMap } from "@/components/status";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { DataTable, type Column } from "@/components/ui/data-table";
import { HelpNote } from "@/components/ui/help-note";
import { StatusBadge } from "@/components/ui/status-badge";
import { RuleDialog } from "./rule-dialog";
import type { RiskCopy } from "./copy";

export function RuleTab({ c, canUpdate }: { c: RiskCopy; canUpdate: boolean }) {
  const typeMap = useRiskTypeMap();
  const [editing, setEditing] = useState<RiskRule | null>(null);
  const rules = useQuery({ queryKey: ["risk-rules"], queryFn: () => api.listRiskRules() });

  const columns: Column<RiskRule>[] = [
    { header: c.colType, cell: (r) => <StatusBadge map={typeMap} value={r.type} /> },
    { header: c.fieldThreshold, cell: (r) => r.threshold, numeric: true },
    {
      header: c.autoBlock,
      cell: (r) => (r.autoBlock ? <Badge tone="danger">{c.yes}</Badge> : <span className="text-muted-foreground">{c.no}</span>),
    },
    { header: c.colRuleUpdatedAt, cell: (r) => fmtTime(r.updatedAt) },
    {
      header: c.colActions,
      cell: (r) => canUpdate && <Button size="sm" variant="ghost" onClick={() => setEditing(r)}>{c.actionEdit}</Button>,
    },
  ];

  return (
    <>
      {!canUpdate && <ReadOnlyNotice what={c.rulesReadOnlyWhat} perm="risk:rule:update" className="mb-3" />}
      <HelpNote className="mb-3">{c.rulesNotice}</HelpNote>
      <DataTable
        columns={columns} rows={rules.data} loading={rules.isLoading}
        error={rules.error} onRetry={() => rules.refetch()}
        rowKey={(r) => r.type} empty={c.emptyRules}
      />
      {editing && (
        <RuleDialog key={editing.type} c={c} rule={editing} typeLabel={typeMap[editing.type].label} onClose={() => setEditing(null)} />
      )}
    </>
  );
}
