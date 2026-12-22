"use client";

// 经营类型：新增、改名排序；启停单独确认。
import * as React from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { MallBusinessTypeView } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Drawer } from "@/components/ui/drawer";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { SectionHeader } from "@/components/ui/section-header";
import { Textarea } from "@/components/ui/textarea";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { showErr, type MallCopy } from "./shared";
import { useInvalidateCatalog } from "./catalog-refresh";

interface TypeForm { creating: boolean; typeCode: string; name: string; sortOrder: string; enabled: boolean; expectedVersion: number; reason: string }

export function TypesSection({ c, canEdit, canPublish }: { c: MallCopy; canEdit: boolean; canPublish: boolean }) {
  const types = useQuery({ queryKey: ["mall-types"], queryFn: () => api.mallBusinessTypes() });
  const defs = useQuery({ queryKey: ["mall-plan-defs"], queryFn: () => api.mallPlanDefinitions() });
  const invalidate = useInvalidateCatalog();
  const { confirm, dialog } = useConfirm();
  const [form, setForm] = React.useState<TypeForm | null>(null);

  const published = (code?: string) => (defs.data ?? []).some((d) => d.typeCode === code && d.currentVersionNo);

  const save = useMutation({
    mutationFn: (f: TypeForm) => f.creating
      ? api.createMallBusinessType({ typeCode: f.typeCode.trim(), name: f.name.trim(), sortOrder: Number(f.sortOrder) || 0,
          enabled: false, expectedVersion: 0, reason: f.reason.trim() })
      : api.updateMallBusinessType(f.typeCode, { name: f.name.trim(), sortOrder: Number(f.sortOrder) || 0, enabled: f.enabled,
          expectedVersion: f.expectedVersion, reason: f.reason.trim() }),
    onSuccess: () => { invalidate(); setForm(null); notify.success(c.toastSaved); },
  });

  const toggle = (row: MallBusinessTypeView) => confirm({
    title: row.draft?.enabled ? c.typeDisableTitle : c.typeEnableTitle,
    desc: row.draft?.enabled ? c.typeDisableDesc : c.typeEnableDesc,
    requireReason: true,
    action: (reason) => api.updateMallBusinessType(row.draft!.typeCode!, {
      name: row.draft!.name!, sortOrder: row.draft!.sortOrder ?? 0, enabled: !row.draft!.enabled, expectedVersion: row.version!, reason,
    }).then(() => { invalidate(); notify.success(c.toastSaved); }),
  });

  const columns: Column<MallBusinessTypeView>[] = [
    { header: c.colTypeCode, cell: (r) => <code className="txt-caption">{r.draft?.typeCode}</code> },
    { header: c.colName, cell: (r) => r.draft?.name },
    { header: c.colSort, numeric: true, cell: (r) => r.draft?.sortOrder },
    { header: c.colCatalog, cell: (r) => published(r.draft?.typeCode) ? <Badge tone="success">{c.typePublished}</Badge> : <Badge tone="muted">{c.typeUnpublished}</Badge> },
    { header: c.colEnabled, cell: (r) => r.draft?.enabled ? <Badge tone="success">{c.enabledOn}</Badge> : <Badge tone="muted">{c.enabledOff}</Badge> },
    { header: c.colVersion, numeric: true, cell: (r) => r.version },
    {
      header: c.colActions, stickyEnd: "always", cell: (r) => (
        <span className="flex gap-2">
          {canEdit && (
            <Button size="sm" variant="outline" onClick={() => setForm({ creating: false, typeCode: r.draft!.typeCode!, name: r.draft!.name ?? "",
              sortOrder: String(r.draft?.sortOrder ?? 0), enabled: !!r.draft?.enabled, expectedVersion: r.version!, reason: "" })}>{c.btnEdit}</Button>
          )}
          {canPublish && (
            <Button size="sm" variant="outline" disabled={!r.draft?.enabled && !published(r.draft?.typeCode)} onClick={() => toggle(r)}>
              {r.draft?.enabled ? c.btnDisable : c.btnEnable}
            </Button>
          )}
        </span>
      ),
    },
  ];

  const valid = form && form.typeCode.trim() && form.name.trim() && form.reason.trim();
  return (
    <section>
      <SectionHeader title={c.secTypes} desc={c.secTypesDesc}
        summary={canEdit && <Button size="sm" onClick={() => setForm({ creating: true, typeCode: "", name: "", sortOrder: "0", enabled: false, expectedVersion: 0, reason: "" })}>{c.btnNewType}</Button>} />
      <DataTable columns={columns} rows={types.data} loading={types.isLoading} error={showErr(types.error)} onRetry={() => types.refetch()}
        rowKey={(r) => r.draft?.typeCode ?? ""} empty={c.typesEmpty} />
      <Drawer open={!!form} onOpenChange={(o) => !o && setForm(null)} title={form?.creating ? c.btnNewType : c.typeEditTitle}
        footer={<Button disabled={!valid} loading={save.isPending} onClick={() => form && save.mutate(form)}>{c.btnSave}</Button>}>
        {form && (
          <div className="space-y-3">
            {form.creating && <Notice tone="info">{c.typeCreateNotice}</Notice>}
            <div className="space-y-1">
              <Label htmlFor="ty-code" required>{c.colTypeCode}</Label>
              <Input id="ty-code" value={form.typeCode} disabled={!form.creating} placeholder="RETAIL"
                onChange={(e) => setForm((f) => f && { ...f, typeCode: e.target.value.toUpperCase() })} />
            </div>
            <div className="space-y-1">
              <Label htmlFor="ty-name" required>{c.colName}</Label>
              <Input id="ty-name" value={form.name} onChange={(e) => setForm((f) => f && { ...f, name: e.target.value })} />
            </div>
            <div className="space-y-1">
              <Label htmlFor="ty-sort">{c.colSort}</Label>
              <Input id="ty-sort" inputMode="numeric" value={form.sortOrder} onChange={(e) => setForm((f) => f && { ...f, sortOrder: e.target.value })} />
            </div>
            <div className="space-y-1">
              <Label htmlFor="ty-reason" required>{c.fieldReason}</Label>
              <Textarea id="ty-reason" value={form.reason} placeholder={c.reasonPh} onChange={(v) => setForm((f) => f && { ...f, reason: v })} />
            </div>
          </div>
        )}
      </Drawer>
      {dialog}
    </section>
  );
}
