"use client";

// 授权码字典（TDD-一期主数据收敛 阶段二）—— **已接真后端** `/ops/auth-codes/**`。
//
// 它与「商家 · 类目授权」是同一个机制的两半，刻意分在两个页面、两套权限：
//   这里  = 定义门槛（一共有哪些证、各要什么资质）→ 影响全平台
//   那边  = 发证（给这家店哪几张）              → 影响一家店
//
// 在此之前授权码只能靠数据库迁移增删 —— 一期收敛要加 PACKAGED_FOOD、停
// SERVICE_REPAIR，全得改代码发版。等于把「平台升级」永久绑在工程排期上。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { AuthCodeAdmin } from "@/lib/types";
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
import { Toolbar } from "@/components/ui/toolbar";
import type { SystemCopy } from "./copy";

export function AuthCodeTab({ c, canWrite }: { c: SystemCopy; canWrite: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  /** `row` 为空 = 新建 */
  const [form, setForm] = useState<{ row: AuthCodeAdmin | null } | null>(null);

  const list = useQuery({ queryKey: ["auth-codes"], queryFn: () => api.listAuthCodeDict() });
  const done = () => { qc.invalidateQueries({ queryKey: ["auth-codes"] }); notify.success(c.acSaved); };

  const enabled = useMutation({
    mutationFn: (v: { code: string; enabled: boolean; reason: string }) =>
      api.setAuthCodeDictEnabled(v.code, v.enabled, v.reason),
    onSuccess: done,
  });
  // 停用与恢复都要写原因：它决定一批商家还能不能上新品，事后要能查到依据
  const toggle = (r: AuthCodeAdmin) => void confirm({
    title: fill(r.enabled ? c.disableTitle : c.enableTitle, { name: r.name }),
    desc: r.enabled ? c.acDisableNote : undefined, danger: r.enabled,
    requireReason: true, reasonHint: c.acReasonLabel,
    action: (reason) => enabled.mutateAsync({ code: r.code, enabled: !r.enabled, reason }),
  });

  const columns: Column<AuthCodeAdmin>[] = [
    { header: c.acColCode, cell: (r) => <code className="txt-caption">{r.code}</code>, align: "start" },
    { header: c.acColName, cell: (r) => r.name },
    // 空 = 无证件要求，不是漏填。显示成「—」会让人以为这里还没配
    { header: c.acColQual, cell: (r) => r.requiredQualification ?? <span className="text-muted-foreground">{c.acNoQual}</span> },
    {
      header: c.acColEnabled,
      cell: (r) => (r.enabled ? <Badge tone="success">{c.acEnabled}</Badge> : <Badge>{c.acDisabled}</Badge>),
    },
    // 两个计数就是「敢不敢动这个码」的全部依据
    { header: c.acColMerchants, cell: (r) => r.merchantCount, numeric: true },
    { header: c.acColCategories, cell: (r) => r.categoryCount, numeric: true },
    ...(canWrite ? [{
      header: c.acColActions,
      cell: (r: AuthCodeAdmin) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setForm({ row: r })}>{c.acEdit}</Button>
          <RowActions actions={[{ label: r.enabled ? c.acDisableAct : c.acEnableAct, danger: r.enabled, onSelect: () => toggle(r) }]} />
        </div>
      ),
    }] : []),
  ];

  return (
    <>
      <HelpNote className="mb-3">{c.acNotice}</HelpNote>
      {canWrite && <Toolbar onAdd={() => setForm({ row: null })} addLabel={c.acNew} />}

      <DataTable
        columns={columns}
        rows={list.data}
        loading={list.isLoading}
        error={list.error}
        onRetry={() => list.refetch()}
        rowKey={(r) => r.code}
        empty={c.acEmpty}
      />
      {form && <AuthCodeDialog c={c} row={form.row} onClose={() => setForm(null)} onDone={() => { setForm(null); done(); }} />}
      {dialog}
    </>
  );
}

/** `code` 只有新建能填 —— 建成之后改它等于换一张证 */
function AuthCodeDialog({ c, row, onClose, onDone }: {
  c: SystemCopy; row: AuthCodeAdmin | null; onClose: () => void; onDone: () => void;
}) {
  const [form, setForm] = useState({
    code: row?.code ?? "", name: row?.name ?? "",
    requiredQualification: row?.requiredQualification ?? "", sort: row?.sort ?? 0,
  });
  const save = useMutation({
    mutationFn: () => api.saveAuthCodeDict({
      code: form.code.trim(),
      name: form.name.trim(),
      requiredQualification: form.requiredQualification.trim() || undefined,
      sort: Number(form.sort) || 0,
    }),
    onSuccess: onDone,
  });
  return (
    <FormDialog open title={row ? c.acEdit : c.acNew} desc={row?.code} onClose={onClose}
      submitText={c.acSave} submitting={save.isPending} disabled={!form.code.trim() || !form.name.trim()}
      onSubmit={() => save.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="ac-code" required>{c.acFieldCode}</Label>
        <Input id="ac-code" className="w-full" value={form.code} disabled={!!row} placeholder={c.acFieldCodePh}
          onChange={(e) => { const code = e.target.value; setForm((p) => ({ ...p, code })); }} />
        {row && <p className="txt-caption text-muted-foreground">{c.acCodeLocked}</p>}
      </div>
      <div className="space-y-1">
        <Label htmlFor="ac-name" required>{c.acFieldName}</Label>
        <Input id="ac-name" className="w-full" value={form.name}
          onChange={(e) => { const name = e.target.value; setForm((p) => ({ ...p, name })); }} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="ac-qual">{c.acFieldQual}</Label>
        <Input id="ac-qual" className="w-full" value={form.requiredQualification} placeholder={c.acFieldQualPh}
          onChange={(e) => { const v = e.target.value; setForm((p) => ({ ...p, requiredQualification: v })); }} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="ac-sort">{c.acFieldSort}</Label>
        <Input id="ac-sort" className="w-24" value={String(form.sort)}
          onChange={(e) => { const sort = Number(e.target.value) || 0; setForm((p) => ({ ...p, sort })); }} />
      </div>
    </FormDialog>
  );
}
