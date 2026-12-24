"use client";

// 经营范围开关（ADR-009 / TDD-一期主数据收敛 阶段二）—— **已接真后端** `/ops/service-scopes/**`。
//
// 档位本身是枚举，永远是那三个；这一页配的是**这一期开放哪几档**。
// 两件事分开是有意的：合成一个的话，在这里放开一档会顺手获得
// 「往 serviceScope 写任意字符串」的能力，而那正是本次修掉的 D1。
//
// 这一页存在的全部理由：拿到 EDI 切平台模式时，运营在这里点开「全平台」即可，
// 不用改代码、不用发版。
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { ServiceScopeConfig } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { HelpNote } from "@/components/ui/help-note";
import type { SystemCopy } from "./copy";

export function ServiceScopeTab({ c, canWrite }: { c: SystemCopy; canWrite: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const list = useQuery({ queryKey: ["service-scopes"], queryFn: () => api.listServiceScopes() });

  const enabled = useMutation({
    mutationFn: (v: { scope: string; enabled: boolean; reason: string }) =>
      api.setServiceScopeEnabled(v.scope, v.enabled, v.reason),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["service-scopes"] }); notify.success(c.scSaved); },
  });

  // 档位名与说明都在文案里，不从后端取：它们是产品定义（ADR-009），不是数据
  const label = (scope: string) =>
    scope === "COMMUNITY" ? c.scCommunity : scope === "CITY" ? c.scCity : c.scPlatform;
  const desc = (scope: string) =>
    scope === "COMMUNITY" ? c.scCommunityDesc : scope === "CITY" ? c.scCityDesc : c.scPlatformDesc;

  const toggle = (r: ServiceScopeConfig) => void confirm({
    title: `${r.enabled ? c.scCloseAct : c.scOpenAct} · ${label(r.scope)}`,
    desc: r.enabled ? c.scLastOneNote : desc(r.scope), danger: r.enabled,
    requireReason: true, reasonHint: c.scReasonLabel,
    action: (reason) => enabled.mutateAsync({ scope: r.scope, enabled: !r.enabled, reason }),
  });

  const columns: Column<ServiceScopeConfig>[] = [
    { header: c.scColScope, cell: (r) => label(r.scope), align: "start" },
    { header: c.scColDesc, cell: (r) => <span className="text-muted-foreground">{desc(r.scope)}</span> },
    {
      header: c.scColEnabled,
      cell: (r) => (r.enabled ? <Badge tone="success">{c.scOpen}</Badge> : <Badge>{c.scClosed}</Badge>),
    },
    // 关之前要知道影响面：关掉一个 300 家店在用的档，和关一个没人用的，是两件事
    { header: c.scColMerchants, cell: (r) => r.merchantCount, numeric: true },
    ...(canWrite ? [{
      header: c.scColActions,
      cell: (r: ServiceScopeConfig) => (
        <RowActions actions={[{ label: r.enabled ? c.scCloseAct : c.scOpenAct, danger: r.enabled, onSelect: () => toggle(r) }]} />
      ),
    }] : []),
  ];

  return (
    <>
      <HelpNote className="mb-3">{c.scNotice}</HelpNote>
      <DataTable
        columns={columns}
        rows={list.data}
        loading={list.isLoading}
        error={list.error}
        onRetry={() => list.refetch()}
        rowKey={(r) => r.scope}
        empty={c.scEmpty}
      />
      {dialog}
    </>
  );
}
