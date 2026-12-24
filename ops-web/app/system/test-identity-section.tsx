"use client";

// 测试身份白名单（TDD-测试身份白名单登录）—— **已接真后端** `/ops/test-identities/**`。
//
// 挂在「测试号固定验证码」页签下面而不另开页签：同一类东西、同一对权限码，
// 另开页签要动菜单、点位码与界面清单，换来的只是多一个入口。
// 类型按有没有 @ 自动认，省一个下拉框，也免得选错类型存进一条永远对不上的记录。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { TestIdentity } from "@/lib/types";
import { fill } from "@/lib/use-copy";
import { Badge } from "@/components/ui/badge";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FormDialog } from "@/components/ui/form-dialog";
import { HelpNote } from "@/components/ui/help-note";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { Toolbar } from "@/components/ui/toolbar";
import type { SystemCopy } from "./copy";

export function TestIdentitySection({ c, canWrite }: { c: SystemCopy; canWrite: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const [creating, setCreating] = useState(false);

  const list = useQuery({ queryKey: ["test-identities"], queryFn: () => api.listTestIdentities() });
  const done = () => { qc.invalidateQueries({ queryKey: ["test-identities"] }); notify.success(c.tpSaved); };

  const enabled = useMutation({
    mutationFn: (v: { id: number; enabled: boolean }) => api.setTestIdentityEnabled(v.id, v.enabled),
    onSuccess: done,
  });
  const remove = useMutation({ mutationFn: (id: number) => api.removeTestIdentity(id), onSuccess: done });

  const toggle = (r: TestIdentity) => void confirm({
    title: fill(r.enabled ? c.disableTitle : c.enableTitle, { name: r.identityValue }),
    desc: r.enabled ? c.tiDisableDesc : c.tiEnableDesc, danger: r.enabled,
    action: () => enabled.mutateAsync({ id: r.id, enabled: !r.enabled }),
  });
  const askRemove = (r: TestIdentity) => void confirm({
    title: fill(c.removeTitle, { name: r.identityValue }), desc: c.tiRemoveDesc, danger: true, confirmText: c.tpRemoveAct,
    action: () => remove.mutateAsync(r.id),
  });

  const columns: Column<TestIdentity>[] = [
    { header: c.tiColType, cell: (r) => (r.identityType === "EMAIL" ? c.tiTypeEmail : c.tiTypePhone), align: "start" },
    { header: c.tiColValue, cell: (r) => <code className="txt-caption">{r.identityValue}</code>, align: "start" },
    {
      header: c.tpColEnabled,
      cell: (r) => (r.enabled ? <Badge tone="warning">{c.tpEnabled}</Badge> : <Badge>{c.tpDisabled}</Badge>),
    },
    {
      header: c.tpColRemark,
      cell: (r) => r.remark ?? <span className="text-muted-foreground">{c.tpNoRemark}</span>,
    },
    ...(canWrite ? [{
      header: c.tpColActions,
      cell: (r: TestIdentity) => (
        <RowActions actions={[
          { label: r.enabled ? c.tpDisableAct : c.tpEnableAct, danger: r.enabled, onSelect: () => toggle(r) },
          { label: c.tpRemoveAct, danger: true, onSelect: () => askRemove(r) },
        ]} />
      ),
    }] : []),
  ];

  return (
    <section className="mt-8">
      <h3 className="txt-title mb-3">{c.tiTitle}</h3>
      <HelpNote className="mb-3">{c.tiNotice}</HelpNote>
      {list.data && !list.data.switchOn && <Notice className="mb-3">{c.tiSwitchOff}</Notice>}
      {canWrite && <Toolbar onAdd={() => setCreating(true)} addLabel={c.tiAdd} />}

      <DataTable
        columns={columns}
        rows={list.data?.items}
        loading={list.isLoading}
        error={list.error}
        onRetry={() => list.refetch()}
        rowKey={(r) => String(r.id)}
        empty={c.tiEmpty}
      />
      {creating && <TestIdentityDialog c={c} onClose={() => setCreating(false)} onDone={() => { setCreating(false); done(); }} />}
      {dialog}
    </section>
  );
}

function TestIdentityDialog({ c, onClose, onDone }: { c: SystemCopy; onClose: () => void; onDone: () => void }) {
  const [value, setValue] = useState("");
  const [remark, setRemark] = useState("");
  const save = useMutation({
    mutationFn: () => {
      const v = value.trim();
      return api.saveTestIdentity({
        identityType: v.includes("@") ? "EMAIL" : "PHONE",
        identityValue: v,
        remark: remark.trim() || undefined,
      });
    },
    onSuccess: onDone,
  });
  return (
    <FormDialog open title={c.tiAdd} onClose={onClose} submitText={c.tpSave} submitting={save.isPending}
      disabled={!value.trim()} onSubmit={() => save.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="ti-value" required>{c.tiColValue}</Label>
        <Input id="ti-value" className="w-full" value={value} placeholder={c.tiFieldValuePh} onChange={(e) => setValue(e.target.value)} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="ti-remark">{c.tpColRemark}</Label>
        <Input id="ti-remark" className="w-full" value={remark} placeholder={c.tiFieldRemarkPh} onChange={(e) => setRemark(e.target.value)} />
      </div>
    </FormDialog>
  );
}
