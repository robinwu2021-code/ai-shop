"use client";

import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type { RoleTemplate, TemplateCommand } from "@/lib/api/contracts/iam";
import { subjects, delta } from "@/lib/catalog";
import { notify } from "@/lib/notify";
import { useCopy } from "@/lib/use-copy";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Button } from "@/components/ui/button";
import { CheckboxField } from "@/components/ui/checkbox";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Drawer } from "@/components/ui/drawer";
import { HelpNote } from "@/components/ui/help-note";
import { Input } from "@/components/ui/input";
import { IAM_COPY } from "./copy";

const blank: RoleTemplate = {
  meta: { category: "BUSINESS", description: "", industry: "", tier: "", sortNo: 200 },
  templateCode: "", rev: 1, name: "", points: [], draft: true, availability: "CLOSED",
  audience: "ALL", entities: [], lockVersion: 0, adoptedCount: 0, publishedPoints: [],
};

export function BizRolesSection({ canEdit, canPublish }: { canEdit: boolean; canPublish: boolean }) {
  const c = useCopy(IAM_COPY);
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const list = useQuery({ queryKey: ["catalog"], queryFn: () => api.templates() });
  const [row, setRow] = useState<RoleTemplate>();
  const [form, setForm] = useState(blank);
  const [ids, setIds] = useState("");
  const [reason, setReason] = useState("");
  const audit = useQuery({ queryKey: ["catalog", "events", row?.templateCode], enabled: !!row?.templateCode,
    queryFn: () => api.templateAudit(row!.templateCode) });
  const edit = (r: RoleTemplate) => { setReason(""); setRow(r); setForm(r); setIds(r.entities.join(", ")); };
  const directory = useQuery({ queryKey: ["biz-roles"], queryFn: () => api.listBizRoles(), enabled: !!row });
  const history = useQuery({ queryKey: ["catalog", row?.templateCode], enabled: !!row?.templateCode,
    queryFn: () => api.templateHistory(row!.templateCode) });
  const save = useMutation({
    mutationFn: (request: () => Promise<void>) => request(),
    onSuccess: () => { void qc.invalidateQueries({ queryKey: ["catalog"] }); setRow(undefined); notify.success(c.catalogSaved); },
    onError: () => notify.error(c.catalogError),
  });
  const columns: Column<RoleTemplate>[] = [
    { header: c.bizRoleCol, cell: r => <span>{r.name}<br/><small>{r.templateCode}</small></span> },
    { header: c.revision, cell: r => <>v{r.rev} · {r.draft ? c.draft : c.published}</> },
    { header: c.bizRolePerms, cell: r => r.points.length },
    { header: c.adopters, cell: r => r.adoptedCount },
    { header: c.applyScope, cell: r => <>{c[r.availability]} · {r.audience === "ALL" ? c.allMerchants : c.pilot}</> },
    { header: c.manageTemplate, cell: r => <Button size="sm" variant="outline" onClick={() => edit(r)}>{c.manageTemplate}</Button> },
  ];
  const archived = row?.availability === "ARCHIVED";
  const change = delta(form.publishedPoints, form.points);
  const base: TemplateCommand = { templateCode: form.templateCode, expectedVersion: form.lockVersion, reason: reason.trim() };
  const dirty = JSON.stringify(form.meta) !== JSON.stringify(row?.meta) || form.name !== row?.name || form.points.join() !== row?.points.join();
  async function execute(title: string, action: () => Promise<void>) {
    if (await confirm({ title: title + " · " + form.name, desc: c.templateInfo + " " + c.adopters + " " + form.adoptedCount }))
      save.mutate(action);
  }
  function availability(state: RoleTemplate["availability"], title: string) {
    if (!row) return;
    const audience = state === "OPEN" ? form.audience : row.audience;
    let entities = row.entities;
    if (state === "OPEN" && audience === "ALLOWLIST") {
      try { entities = subjects(ids); } catch { notify.error(c.invalidList); return; }
    }
    void execute(title, () => api.setAvailability({ ...base, availability: state, audience, entities }));
  }
  return <section className="space-y-3">
    <HelpNote>{c.templateInfo}</HelpNote>
    {canEdit && <Button onClick={() => edit(blank)}>{c.addTemplate}</Button>}
    <DataTable columns={columns} rows={list.data} loading={list.isLoading} error={list.error}
      onRetry={() => list.refetch()} rowKey={r => r.templateCode} empty={c.bizRoleEmpty}/>
    <Drawer open={!!row} onOpenChange={o => { if (!o) setRow(undefined); }} title={c.templateTitle}>
      <fieldset disabled={save.isPending} className="space-y-4">
        <label>{c.roleId}<Input disabled={!!row?.templateCode} value={form.templateCode}
          onChange={e => { const value = e.target.value.trim().toUpperCase(); setForm(prev => ({ ...prev, templateCode: value })); }}/></label>
        <label>{c.roleLabel}<Input disabled={archived || !canEdit} maxLength={16} value={form.name}
          onChange={e => { const value = e.target.value; setForm(prev => ({ ...prev, name: value })); }}/></label>
        <fieldset disabled={archived || !canEdit} className="grid gap-2 sm:grid-cols-2">
          {(["category", "description", "sortNo", "industry", "tier"] as const).map(k =>
            <label key={k}>{c[k === "description" ? "descriptionLabel" : k]}
              <Input type={k === "sortNo" ? "number" : "text"} value={form.meta[k]}
                onChange={e => { const v = e.target.value; setForm(prev => ({ ...prev, meta: { ...prev.meta,
                  [k]: k === "sortNo" ? Number(v) : k === "category" ? v.toUpperCase() : v } })); }}/>
            </label>)}
        </fieldset>
        {(canEdit || canPublish) && <label>{c.templateReason}<Input value={reason} maxLength={255}
          onChange={e => setReason(e.target.value)}/></label>}
        <p>{c.addedCodes} {change.added.join(", ") || "—"}<br/>{c.removedCodes} {change.removed.join(", ") || "—"}</p>
        {!archived && <div className="flex flex-wrap gap-2">
          {canEdit && <Button disabled={!base.reason || !form.points.length || !form.name.trim() || !form.templateCode}
            onClick={() => save.mutate(() => api.saveTemplate({ ...base, meta: form.meta, name: form.name, points: form.points }))}>{c.draftSave}</Button>}
          {canPublish && row?.templateCode && row.draft && <Button disabled={dirty || !base.reason}
            onClick={() => execute(c.publishTemplate, () => api.publishTemplate(base))}>{c.publishTemplate}</Button>}
        </div>}
        {row?.templateCode && <div className="space-y-2">
          {canPublish && !archived && <>
            <CheckboxField label={c.pilot} checked={form.audience === "ALLOWLIST"}
              onChange={v => setForm(prev => ({ ...prev, audience: v === true ? "ALLOWLIST" : "ALL" }))}/>
            {form.audience === "ALLOWLIST" && <Input aria-label={c.membersList} placeholder={c.membersList}
              value={ids} onChange={e => setIds(e.target.value)}/>}
          </>}
          {canPublish && <fieldset disabled={!base.reason} className="flex flex-wrap gap-2">
            {!archived && form.publishedPoints.length > 0 && <Button variant="outline" disabled={dirty}
              onClick={() => availability("OPEN", c.applyScope)}>{row.availability === "OPEN" ? c.applyScope : c.allow}</Button>}
            {row.availability !== "CLOSED" && <Button variant="outline"
              onClick={() => availability("CLOSED", archived ? c.restore : c.stop)}>{archived ? c.restore : c.stop}</Button>}
            {row.availability === "CLOSED" && <Button variant="outline" onClick={() => availability("ARCHIVED", c.archive)}>{c.archive}</Button>}
          </fieldset>}
          <details><summary>{c.templateAudit}</summary>{audit.data?.map((e, i) =>
            <p key={i}>{e.time} · {e.actor} · {e.action} · {e.reason}</p>)}</details>
          <details><summary>{c.past}</summary>{history.data?.map(h =>
            <p key={h.rev}>v{h.rev} {h.name} · {h.points.join(", ")}</p>)}</details>
        </div>}
        <fieldset disabled={archived || !canEdit} className="grid gap-2 sm:grid-cols-2">
          {directory.data?.points.map(p => <CheckboxField key={p.code} label={<span>{p.label} <small>{p.code}</small></span>}
            checked={form.points.includes(p.code)} onChange={v => setForm(prev => ({ ...prev,
              points: v === true ? [...prev.points, p.code] : prev.points.filter(x => x !== p.code) }))}/>)}
        </fieldset>
      </fieldset>
    </Drawer>
    {dialog}
  </section>;
}
