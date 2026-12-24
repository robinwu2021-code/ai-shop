"use client";

// 角色模板的两张表单：草稿（新增 / 编辑）、开放范围。
import { useState } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type { RoleTemplate } from "@/lib/api/contracts/iam";
import { delta, subjects } from "@/lib/catalog";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { Button } from "@/components/ui/button";
import { CheckboxField } from "@/components/ui/checkbox";
import { Drawer, DrawerSection } from "@/components/ui/drawer";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import type { IamCopy } from "./copy";

const blank: RoleTemplate = {
  meta: { category: "BUSINESS", description: "", industry: "", tier: "", sortNo: 200 },
  templateCode: "", rev: 1, name: "", points: [], draft: true, availability: "CLOSED",
  audience: "ALL", entities: [], lockVersion: 0, adoptedCount: 0, publishedPoints: [],
};

/** 只存草稿：商家看不到，要另行发布 */
export function TemplateFormDrawer({ c, row, onClose, onDone }: {
  c: IamCopy; row: RoleTemplate | null; onClose: () => void; onDone: () => void;
}) {
  const { t } = useI18n();
  const [form, setForm] = useState(row ?? blank);
  const [reason, setReason] = useState("");
  const directory = useQuery({ queryKey: ["biz-roles"], queryFn: () => api.listBizRoles() });
  const change = delta(form.publishedPoints, form.points);
  const save = useMutation({
    mutationFn: () => api.saveTemplate({
      templateCode: form.templateCode, expectedVersion: form.lockVersion, reason: reason.trim(),
      meta: form.meta, name: form.name, points: form.points,
    }),
    onSuccess: onDone,
  });

  return (
    <Drawer
      open onOpenChange={(o) => !o && onClose()} title={row ? c.templateEdit : c.addTemplate} desc={row?.templateCode} width="w-[560px]"
      footer={<>
        <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
        <Button loading={save.isPending} onClick={() => save.mutate()}
          disabled={!reason.trim() || !form.points.length || !form.name.trim() || !form.templateCode}>{c.draftSave}</Button>
      </>}
    >
      <fieldset disabled={save.isPending} className="space-y-4">
        <label>{c.roleId}<Input disabled={!!row} value={form.templateCode}
          onChange={(e) => { const value = e.target.value.trim().toUpperCase(); setForm((prev) => ({ ...prev, templateCode: value })); }} /></label>
        <label>{c.roleLabel}<Input maxLength={16} value={form.name}
          onChange={(e) => { const value = e.target.value; setForm((prev) => ({ ...prev, name: value })); }} /></label>
        <div className="grid gap-2 sm:grid-cols-2">
          {(["category", "description", "sortNo", "industry", "tier"] as const).map((k) =>
            <label key={k}>{c[k === "description" ? "descriptionLabel" : k]}
              <Input type={k === "sortNo" ? "number" : "text"} value={form.meta[k]}
                onChange={(e) => { const v = e.target.value; setForm((prev) => ({ ...prev, meta: { ...prev.meta,
                  [k]: k === "sortNo" ? Number(v) : k === "category" ? v.toUpperCase() : v } })); }} />
            </label>)}
        </div>
        <label>{c.templateReason}<Input value={reason} maxLength={255} onChange={(e) => setReason(e.target.value)} /></label>
        <DrawerSection title={c.bizRolePerms}>
          <p className="mb-2">{c.addedCodes} {change.added.join(", ") || "—"}<br />{c.removedCodes} {change.removed.join(", ") || "—"}</p>
          <div className="grid gap-2 sm:grid-cols-2">
            {directory.data?.points.map((p) => <CheckboxField key={p.code} label={<span>{p.label} <small>{p.code}</small></span>}
              checked={form.points.includes(p.code)} onChange={(v) => setForm((prev) => ({ ...prev,
                points: v === true ? [...prev.points, p.code] : prev.points.filter((x) => x !== p.code) }))} />)}
          </div>
        </DrawerSection>
      </fieldset>
    </Drawer>
  );
}

/** 开放给谁：全部商家，或名单里的主体 */
export function TemplateOpenDialog({ c, row, onClose, onDone }: {
  c: IamCopy; row: RoleTemplate; onClose: () => void; onDone: () => void;
}) {
  const [allowlist, setAllowlist] = useState(row.audience === "ALLOWLIST");
  const [ids, setIds] = useState(row.entities.join(", "));
  const [reason, setReason] = useState("");
  const open = useMutation({
    mutationFn: (entities: string[]) => api.setAvailability({
      templateCode: row.templateCode, expectedVersion: row.lockVersion, reason: reason.trim(),
      availability: "OPEN", audience: allowlist ? "ALLOWLIST" : "ALL", entities,
    }),
    onSuccess: onDone,
  });
  const submit = () => {
    let entities = row.entities;
    if (allowlist) {
      try { entities = subjects(ids); } catch { notify.error(c.invalidList); return; }
    }
    open.mutate(entities);
  };
  const title = row.availability === "OPEN" ? c.applyScope : c.allow;
  return (
    <FormDialog open title={title} desc={`${row.name} · ${row.templateCode}`} onClose={onClose}
      submitText={title} submitting={open.isPending} disabled={!reason.trim()} onSubmit={submit}>
      <Notice>{c.templateInfo} {c.adopters} {row.adoptedCount}</Notice>
      <CheckboxField label={c.pilot} checked={allowlist} onChange={(v) => setAllowlist(v === true)} />
      {allowlist && <Input aria-label={c.membersList} placeholder={c.membersList} value={ids} onChange={(e) => setIds(e.target.value)} />}
      <div className="space-y-1">
        <Label htmlFor="rt-open-reason" required>{c.templateReason}</Label>
        <Input id="rt-open-reason" value={reason} maxLength={255} onChange={(e) => setReason(e.target.value)} />
      </div>
    </FormDialog>
  );
}
