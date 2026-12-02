"use client";
// 商家端预置角色的权限码（n_base 四域 WP4 后端、WP7 界面；TDD-B端角色授权单一真源 O-D5-01）。
// 判权只读库里的 mch_role_point，所以预置角色加 / 减一个码由运营在这里改，不发版。码表与中文说明都由后端给，前端不抄一份。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type { BizRole } from "@/lib/api/contracts/iam";
import { notify } from "@/lib/notify";
import { fill, useCopy } from "@/lib/use-copy";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Button } from "@/components/ui/button";
import { CheckboxField } from "@/components/ui/checkbox";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Drawer } from "@/components/ui/drawer";
import { HelpNote } from "@/components/ui/help-note";
import { IAM_COPY } from "./copy";

export function BizRolesSection({ canGrant }: { canGrant: boolean }) {
  const c = useCopy(IAM_COPY);
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const q = useQuery({ queryKey: ["biz-roles"], queryFn: () => api.listBizRoles() });
  const [editing, setEditing] = useState<BizRole | null>(null);
  const [checked, setChecked] = useState<string[]>([]);
  const save = useMutation({
    mutationFn: (v: { roleCode: string; points: string[] }) => api.setBizRolePoints(v.roleCode, v.points),
    onSuccess: () => { void qc.invalidateQueries({ queryKey: ["biz-roles"] }); setEditing(null); notify.success(c.bizRoleSaved); },
  });
  const columns: Column<BizRole>[] = [
    { header: c.bizRoleCol, cell: r => <span>{r.name}<br /><small>{r.roleCode}</small></span> },
    { header: c.bizRolePerms, cell: r => r.permLabels.join(" · ") },
    ...(canGrant ? [{ header: c.bizRoleEdit, cell: (r: BizRole) => <Button size="sm" variant="outline" onClick={() => { setEditing(r); setChecked(r.perms); }}>{c.bizRoleEdit}</Button> }] : []),
  ];
  const toggle = (code: string, on: boolean) => setChecked(prev => on ? [...new Set([...prev, code])] : prev.filter(x => x !== code));
  return <section className="mt-6 space-y-3">
    <h2 className="txt-title">{c.bizRolesTitle}</h2>
    <HelpNote>{c.bizRolesNotice}</HelpNote>
    <DataTable columns={columns} rows={q.data?.roles} loading={q.isLoading} error={q.error} onRetry={() => q.refetch()} rowKey={r => r.roleCode} empty={c.bizRoleEmpty} />
    <Drawer open={!!editing} onOpenChange={o => { if (!o) setEditing(null); }} title={editing ? fill(c.bizRoleEditTitle, { role: editing.name }) : ""}
      footer={editing ? <div className="flex items-center gap-2">
        <Button disabled={!checked.length} loading={save.isPending} onClick={async () => {
          const ok = await confirm({ title: fill(c.bizRoleConfirmTitle, { role: editing.name }), desc: c.bizRoleConfirmDesc });
          if (ok) save.mutate({ roleCode: editing.roleCode, points: checked });
        }}>{c.save}</Button>
        <span className="txt-caption text-muted-foreground">{checked.length ? fill(c.selectedN, { n: checked.length }) : c.bizRoleNeedOne}</span>
      </div> : null}>
      <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
        {(q.data?.points ?? []).map(p => <CheckboxField key={p.code} label={<span>{p.label} <small className="text-muted-foreground">{p.code}</small></span>}
          checked={checked.includes(p.code)} onChange={v => toggle(p.code, v === true)} />)}
      </div>
    </Drawer>
    {dialog}
  </section>;
}
