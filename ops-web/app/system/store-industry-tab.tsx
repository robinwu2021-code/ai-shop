"use client";

import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { SaveStoreIndustry, StoreIndustry } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { DataTable, type Column } from "@/components/ui/data-table";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Drawer, FieldGrid } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Switch } from "@/components/ui/switch";
import { HelpNote } from "@/components/ui/help-note";
import { Notice } from "@/components/ui/notice";
import { Toolbar } from "@/components/ui/toolbar";
import { useI18n } from "@/lib/i18n";
import { fill } from "@/lib/use-copy";
import type { SystemCopy } from "./copy";

export function StoreIndustryTab({ c, canWrite }: { c: SystemCopy; canWrite: boolean }) {
  const { t } = useI18n();
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const rows = useQuery({ queryKey: ["store-industries"], queryFn: () => api.listStoreIndustries() });
  const [form, setForm] = useState<SaveStoreIndustry | null>(null);
  const parents = (rows.data ?? []).filter((r) => !r.subIndustryCode);
  const save = useMutation({
    mutationFn: (command: SaveStoreIndustry) => api.saveStoreIndustry(command),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["store-industries"] }); setForm(null); notify.success(c.siSaved); },
  });
  // 经营类型（顶层）在套餐管理维护，这里只新建、编辑挂在它下面的子行业
  const create = () => setForm({ industryCode: "", subIndustryCode: "",
    nameZh: "", nameTw: "", nameEn: "", sort: 0, enabled: false, expectedVersion: null, reason: "" });
  const toCommand = (r: StoreIndustry): SaveStoreIndustry => {
    const { version, businessTypeCode: _type, ...fields } = r;
    return { ...fields, expectedVersion: version, reason: "" };
  };
  // 启停单独一个动作：编辑表单只改名称与排序，不顺手把停用的行打开
  const toggle = (r: StoreIndustry) => void confirm({
    title: fill(r.enabled ? c.disableTitle : c.enableTitle, { name: r.nameZh }),
    desc: r.enabled ? c.siDisableNote : undefined, danger: r.enabled,
    requireReason: true, reasonHint: c.siReason,
    action: (reason) => save.mutateAsync({ ...toCommand(r), enabled: !r.enabled, reason }),
  });
  const columns: Column<StoreIndustry>[] = [
    { header: c.siIndustry, cell: (r) => r.industryCode },
    { header: c.siSub, cell: (r) => r.subIndustryCode || c.siParent },
    { header: c.siZh, cell: (r) => r.nameZh },
    { header: c.siTw, cell: (r) => r.nameTw },
    { header: c.siSort, cell: (r) => r.sort, numeric: true },
    { header: c.siEnabled, cell: (r) => <div className="flex gap-1"><Badge tone={r.enabled ? "success" : "muted"}>{r.enabled ? c.siEnabled : c.siDisabled}</Badge>
      {!!r.subIndustryCode && parents.some((p) => p.industryCode === r.industryCode && !p.enabled) && <Badge tone="warning">{c.siParentOff}</Badge>}</div> },
    { header: c.siVersion, cell: (r) => r.version, numeric: true },
    ...(canWrite ? [{ header: c.colActions, cell: (r: StoreIndustry) => !!r.subIndustryCode && <div className="flex items-center gap-2">
      <Button size="sm" variant="ghost" onClick={() => setForm(toCommand(r))}>{c.siEdit}</Button>
      <RowActions actions={[{ label: r.enabled ? c.actDisable : c.actEnable, danger: r.enabled, onSelect: () => toggle(r) }]} />
    </div> }] : []),
  ];
  const creating = form?.expectedVersion === null;
  const valid = form && parents.some((p) => p.industryCode === form.industryCode)
    && /^[A-Za-z0-9_.:-]{1,32}$/.test(form.subIndustryCode)
    && form.nameZh.trim() && form.nameTw.trim() && form.reason.trim() && Number.isInteger(form.sort) && form.sort >= 0;

  return <div className="space-y-4">
    <HelpNote>{c.siHelp}</HelpNote>
    {canWrite && !!parents.length && <Toolbar onAdd={create} addLabel={c.siNewSub} />}
    {rows.data && !parents.length && <Notice tone="info">{c.siNoTypes}</Notice>}
    <DataTable columns={columns} rows={rows.data} loading={rows.isLoading} error={rows.error}
      onRetry={() => rows.refetch()} rowKey={(r) => `${r.industryCode}:${r.subIndustryCode}`} empty={c.siEmpty} />
    <Drawer open={!!form} onOpenChange={(open) => !open && setForm(null)} title={creating ? c.siNewSub : c.siEditTitle} width="w-[560px]"
      footer={form && <>
        <Button variant="outline" onClick={() => setForm(null)}>{t("common.cancel")}</Button>
        <Button disabled={!canWrite || !valid} loading={save.isPending} onClick={() => save.mutate(form)}>{c.siSave}</Button>
      </>}>
      {form && <div className="space-y-4">
        <FieldGrid>
          <div><Label htmlFor="si-industry">{c.siIndustry}</Label>
            <Select id="si-industry" value={form.industryCode} disabled={form.expectedVersion !== null}
              onChange={(e) => { const value = e.target.value; setForm((f) => f && { ...f, industryCode: value }); }}>
              <option value="">{c.siChoose}</option>{parents.map((p) => <option key={p.industryCode} value={p.industryCode}>{p.nameZh} · {p.industryCode}</option>)}
            </Select></div>
          <div><Label htmlFor="si-sub">{c.siSub}</Label><Input id="si-sub" value={form.subIndustryCode} maxLength={32}
            disabled={form.expectedVersion !== null} onChange={(e) => { const value = e.target.value; setForm((f) => f && { ...f, subIndustryCode: value }); }} /></div>
          <div><Label htmlFor="si-zh">{c.siZh}</Label><Input id="si-zh" value={form.nameZh} maxLength={32} onChange={(e) => { const value = e.target.value; setForm((f) => f && { ...f, nameZh: value }); }} /></div>
          <div><Label htmlFor="si-tw">{c.siTw}</Label><Input id="si-tw" value={form.nameTw} maxLength={32} onChange={(e) => { const value = e.target.value; setForm((f) => f && { ...f, nameTw: value }); }} /></div>
          <div><Label htmlFor="si-en">{c.siEn}</Label><Input id="si-en" value={form.nameEn ?? ""} maxLength={64} onChange={(e) => { const value = e.target.value; setForm((f) => f && { ...f, nameEn: value }); }} /></div>
          <div><Label htmlFor="si-sort">{c.siSort}</Label><Input id="si-sort" type="number" min={0} value={form.sort} onChange={(e) => { const value = Number(e.target.value); setForm((f) => f && { ...f, sort: value }); }} /></div>
        </FieldGrid>
        {creating && <><Label htmlFor="si-enabled">{c.siEnabled}</Label><Switch id="si-enabled" checked={form.enabled} onChange={(enabled) => setForm((f) => f && { ...f, enabled })} /></>}
        <Label htmlFor="si-reason">{c.siReason}</Label><Input id="si-reason" value={form.reason} maxLength={1024} onChange={(e) => { const value = e.target.value; setForm((f) => f && { ...f, reason: value }); }} />
      </div>}
    </Drawer>
    {dialog}
  </div>;
}
