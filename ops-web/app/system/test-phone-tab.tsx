"use client";

// 测试号固定验证码白名单（TDD-测试号固定验证码）—— **已接真后端** `/ops/test-phones/**`。
//
// 这一页与旁边几个 tab 有一处不同，值得写下来：**它管的不是配置，是钥匙**。
// 列表里的号请求验证码时不发真实短信，收到的码恒为这里配的值 —— 也就是说
// 能看这一页就等于知道那几个号的登录码，所以读与写各有一个独立权限码，
// 两个都不配给任何角色，只有超管的通配能到（见 Perms.SYSTEM_TESTPHONE_UPDATE）。
//
// 页面上刻意把「已有账号的号录不进来」单独摆一条说明（tpGuard）：
// 真正拦住「拿白名单登进别人的店」的是后端那条护栏，不是权限码。
// 不说的话，下一个人会以为这里只是个白名单，顺手把店主的号加进去试功能。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { OtpTestPhone } from "@/lib/types";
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
import { Notice } from "@/components/ui/notice";
import { Toolbar } from "@/components/ui/toolbar";
import type { SystemCopy } from "./copy";

export function TestPhoneTab({ c, canWrite }: { c: SystemCopy; canWrite: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  /** `row` 为空 = 新录一个 */
  const [form, setForm] = useState<{ row: OtpTestPhone | null } | null>(null);

  const list = useQuery({ queryKey: ["test-phones"], queryFn: () => api.listTestPhones() });
  const done = () => { qc.invalidateQueries({ queryKey: ["test-phones"] }); notify.success(c.tpSaved); };

  const enabled = useMutation({
    mutationFn: (v: { id: number; enabled: boolean }) => api.setTestPhoneEnabled(v.id, v.enabled),
    onSuccess: done,
  });
  const remove = useMutation({ mutationFn: (id: number) => api.removeTestPhone(id), onSuccess: done });

  const toggle = (r: OtpTestPhone) => void confirm({
    title: fill(r.enabled ? c.disableTitle : c.enableTitle, { name: r.phone }),
    desc: r.enabled ? c.tpDisableDesc : c.tpEnableDesc, danger: r.enabled,
    action: () => enabled.mutateAsync({ id: r.id, enabled: !r.enabled }),
  });
  const askRemove = (r: OtpTestPhone) => void confirm({
    title: fill(c.removeTitle, { name: r.phone }), desc: c.tpRemoveDesc, danger: true, confirmText: c.tpRemoveAct,
    action: () => remove.mutateAsync(r.id),
  });

  const columns: Column<OtpTestPhone>[] = [
    { header: c.tpColPhone, cell: (r) => <code className="txt-caption">{r.phone}</code>, align: "start" },
    // 明文显示：不显示的话运营没法把它填进苹果审核资料，而那是这张表的全部意义
    { header: c.tpColCode, cell: (r) => <code className="txt-caption">{r.code}</code>, align: "start" },
    {
      header: c.tpColEnabled,
      cell: (r) => (r.enabled ? <Badge tone="warning">{c.tpEnabled}</Badge> : <Badge>{c.tpDisabled}</Badge>),
    },
    // 空 = 没写，不是「没有原因」—— 显示成「—」会让人以为这一列不用填
    {
      header: c.tpColRemark,
      cell: (r) => r.remark ?? <span className="text-muted-foreground">{c.tpNoRemark}</span>,
    },
    ...(canWrite ? [{
      header: c.tpColActions,
      cell: (r: OtpTestPhone) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setForm({ row: r })}>{c.tpEdit}</Button>
          <RowActions actions={[
            { label: r.enabled ? c.tpDisableAct : c.tpEnableAct, danger: r.enabled, onSelect: () => toggle(r) },
            { label: c.tpRemoveAct, danger: true, onSelect: () => askRemove(r) },
          ]} />
        </div>
      ),
    }] : []),
  ];

  return (
    <>
      <HelpNote className="mb-3">{c.tpNotice}</HelpNote>
      <Notice className="mb-3">{c.tpGuard}</Notice>
      {canWrite && <Toolbar onAdd={() => setForm({ row: null })} addLabel={c.tpNew} />}

      <DataTable
        columns={columns}
        rows={list.data}
        loading={list.isLoading}
        error={list.error}
        onRetry={() => list.refetch()}
        rowKey={(r) => String(r.id)}
        empty={c.tpEmpty}
      />
      {form && <TestPhoneDialog c={c} row={form.row} onClose={() => setForm(null)} onDone={() => { setForm(null); done(); }} />}
      {dialog}
    </>
  );
}

function TestPhoneDialog({ c, row, onClose, onDone }: {
  c: SystemCopy; row: OtpTestPhone | null; onClose: () => void; onDone: () => void;
}) {
  const [form, setForm] = useState({ phone: row?.phone ?? "", code: row?.code ?? "", remark: row?.remark ?? "" });
  const save = useMutation({
    mutationFn: () => api.saveTestPhone({
      phone: form.phone.trim(),
      code: form.code.trim(),
      remark: form.remark.trim() || undefined,
    }),
    onSuccess: onDone,
  });
  return (
    <FormDialog open title={row ? c.tpEdit : c.tpNew} desc={row?.phone} onClose={onClose}
      submitText={c.tpSave} submitting={save.isPending} disabled={!form.phone.trim() || !form.code.trim()}
      onSubmit={() => save.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="tp-phone" required>{c.tpFieldPhone}</Label>
        <Input id="tp-phone" className="w-full" value={form.phone} disabled={!!row} placeholder={c.tpFieldPhonePh}
          onChange={(e) => { const phone = e.target.value; setForm((p) => ({ ...p, phone })); }} />
        {row && <p className="txt-caption text-muted-foreground">{c.tpPhoneLocked}</p>}
      </div>
      <div className="space-y-1">
        <Label htmlFor="tp-code" required>{c.tpFieldCode}</Label>
        <Input id="tp-code" className="w-full" value={form.code} placeholder={c.tpFieldCodePh}
          onChange={(e) => { const code = e.target.value; setForm((p) => ({ ...p, code })); }} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="tp-remark">{c.tpFieldRemark}</Label>
        <Input id="tp-remark" className="w-full" value={form.remark} placeholder={c.tpFieldRemarkPh}
          onChange={(e) => { const remark = e.target.value; setForm((p) => ({ ...p, remark })); }} />
        {/* 理由放常驻说明不放 placeholder：placeholder 一打字就消失，
            而最该看见「不写清楚半年后没人敢删」的那一刻正是在打字 */}
        <p className="txt-caption text-muted-foreground">{c.tpRemarkWhy}</p>
      </div>
    </FormDialog>
  );
}
