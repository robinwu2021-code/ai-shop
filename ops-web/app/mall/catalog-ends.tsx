"use client";

// 业务端：登记与编辑（验收引用来自部署选项，不可手填）。
import * as React from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { MallBusinessEndView, MallEndScope, MallReleaseStatus } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { CheckboxField } from "@/components/ui/checkbox";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Drawer, Field, FieldGrid } from "@/components/ui/drawer";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { SectionHeader } from "@/components/ui/section-header";
import { Textarea } from "@/components/ui/textarea";
import { showErr, type MallCopy } from "./shared";
import { useInvalidateCatalog } from "./catalog-refresh";

interface EndForm {
  creating: boolean; deploymentNo: string; code: string; entitlementCode: string; name: string; scope: MallEndScope;
  allowedBusinessTypes: string[]; releaseStatus: MallReleaseStatus; saleEnabled: boolean; bootstrapRequired: boolean;
  enabled: boolean; expectedVersion: number; reason: string;
}

export function EndsSection({ c, canEdit }: { c: MallCopy; canEdit: boolean }) {
  const ends = useQuery({ queryKey: ["mall-ends"], queryFn: () => api.mallBusinessEnds() });
  const types = useQuery({ queryKey: ["mall-types"], queryFn: () => api.mallBusinessTypes() });
  const deployments = useQuery({ queryKey: ["mall-deployments"], queryFn: () => api.mallDeploymentOptions() });
  const invalidate = useInvalidateCatalog();
  const [form, setForm] = React.useState<EndForm | null>(null);

  const save = useMutation({
    mutationFn: (f: EndForm) => api.saveMallBusinessEnd({
      code: f.code, entitlementCode: f.entitlementCode, name: f.name.trim(), scope: f.scope, allowedBusinessTypes: f.allowedBusinessTypes,
      releaseStatus: f.releaseStatus, saleEnabled: f.saleEnabled, bootstrapRequired: f.bootstrapRequired, enabled: f.enabled,
      deploymentNo: f.deploymentNo || null, expectedVersion: f.expectedVersion, reason: f.reason.trim(),
    }),
    onSuccess: () => { invalidate(); setForm(null); notify.success(c.toastSaved); },
  });

  const pick = (no: string) => {
    const d = deployments.data?.find((x) => x.deploymentNo === no);
    setForm((f) => f && (d
      ? { ...f, deploymentNo: no, code: d.code ?? "", entitlementCode: d.entitlementCode ?? "", name: f.name || (d.name ?? ""),
          allowedBusinessTypes: f.allowedBusinessTypes.filter((t) => d.allowedBusinessTypes?.includes(t)) }
      : { ...f, deploymentNo: "", releaseStatus: f.releaseStatus === "VERIFIED" ? "PLANNED" : f.releaseStatus }));
  };

  const edit = (r: MallBusinessEndView) => {
    const d = r.draft!;
    const dep = deployments.data?.find((x) => x.acceptanceRef && x.acceptanceRef === d.acceptanceRef);
    setForm({ creating: false, deploymentNo: dep?.deploymentNo ?? "", code: d.code!, entitlementCode: d.entitlementCode!, name: d.name ?? "",
      scope: d.scope ?? "STORE", allowedBusinessTypes: d.allowedBusinessTypes ?? [], releaseStatus: d.releaseStatus ?? "PLANNED",
      saleEnabled: !!d.saleEnabled, bootstrapRequired: !!d.bootstrapRequired, enabled: !!d.enabled, expectedVersion: r.version!, reason: "" });
  };

  const selectedDep = deployments.data?.find((x) => x.deploymentNo === form?.deploymentNo);
  const columns: Column<MallBusinessEndView>[] = [
    { header: c.colEndCode, cell: (r) => <code className="txt-caption">{r.draft?.code}</code> },
    { header: c.colName, cell: (r) => r.draft?.name },
    { header: c.colTypes, cell: (r) => (r.draft?.allowedBusinessTypes ?? []).join(" / ") },
    { header: c.colRelease, cell: (r) => <Badge tone={r.draft?.releaseStatus === "VERIFIED" ? "success" : r.draft?.releaseStatus === "RETIRED" ? "muted" : "warning"}>{r.draft?.releaseStatus}</Badge> },
    { header: c.colEndFlags, cell: (r) => (
      <span className="flex flex-wrap gap-1">
        {r.draft?.bootstrapRequired && <Badge tone="info">{c.endBootstrap}</Badge>}
        {r.draft?.saleEnabled && <Badge tone="default">{c.endSaleEnabled}</Badge>}
        {!r.draft?.enabled && <Badge tone="muted">{c.enabledOff}</Badge>}
      </span>
    ) },
    { header: c.colAcceptance, cell: (r) => r.draft?.acceptanceRef ? <code className="txt-caption">{r.draft.acceptanceRef}</code> : <span className="text-muted-foreground">{c.endNoAcceptance}</span> },
    { header: c.colVersion, numeric: true, cell: (r) => r.version },
    { header: c.colActions, stickyEnd: "always", cell: (r) => canEdit ? <Button size="sm" variant="outline" onClick={() => edit(r)}>{c.btnEdit}</Button> : null },
  ];

  const valid = form && form.code && form.entitlementCode && form.name.trim() && form.reason.trim() && form.allowedBusinessTypes.length > 0
    && (form.releaseStatus !== "VERIFIED" || !!form.deploymentNo);
  return (
    <section>
      <SectionHeader title={c.secEnds} desc={c.secEndsDesc}
        summary={canEdit && <Button size="sm" onClick={() => setForm({ creating: true, deploymentNo: "", code: "", entitlementCode: "", name: "", scope: "STORE",
          allowedBusinessTypes: [], releaseStatus: "PLANNED", saleEnabled: false, bootstrapRequired: false, enabled: false, expectedVersion: 0, reason: "" })}>{c.btnNewEnd}</Button>} />
      <DataTable columns={columns} rows={ends.data} loading={ends.isLoading} error={showErr(ends.error)} onRetry={() => ends.refetch()}
        rowKey={(r) => r.draft?.code ?? ""} empty={c.endsEmpty} />
      <Drawer open={!!form} onOpenChange={(o) => !o && setForm(null)} title={form?.creating ? c.btnNewEnd : c.endEditTitle} width="w-[520px]"
        footer={<Button disabled={!valid} loading={save.isPending} onClick={() => form && save.mutate(form)}>{c.btnSave}</Button>}>
        {form && (
          <div className="space-y-3">
            <Notice tone="info">{c.endDeploymentNotice}</Notice>
            <div className="space-y-1">
              <Label htmlFor="end-dep">{c.fieldDeployment}</Label>
              <Select id="end-dep" className="w-full" value={form.deploymentNo} onChange={(e) => pick(e.target.value)}>
                <option value="">{c.deploymentNone}</option>
                {(deployments.data ?? []).map((d) => <option key={d.deploymentNo} value={d.deploymentNo}>{d.name} ({d.code})</option>)}
              </Select>
              {deployments.data?.length === 0 && <p className="txt-caption text-muted-foreground">{c.deploymentEmpty}</p>}
            </div>
            {selectedDep && (
              <FieldGrid>
                <Field label={c.fieldClientId}><code className="txt-caption">{selectedDep.clientId}</code></Field>
                <Field label={c.fieldRoutePolicy}><code className="txt-caption">{selectedDep.routePolicyRef}</code></Field>
                <Field label={c.fieldAcceptance}><code className="txt-caption">{selectedDep.acceptanceRef}</code></Field>
              </FieldGrid>
            )}
            <div className="space-y-1">
              <Label htmlFor="end-code" required>{c.colEndCode}</Label>
              <Input id="end-code" value={form.code} disabled={!!form.deploymentNo || !form.creating}
                onChange={(e) => setForm((f) => f && { ...f, code: e.target.value.toUpperCase() })} />
            </div>
            <div className="space-y-1">
              <Label htmlFor="end-ent" required>{c.fieldEntitlement}</Label>
              <Input id="end-ent" value={form.entitlementCode} disabled={!!form.deploymentNo || !form.creating}
                onChange={(e) => setForm((f) => f && { ...f, entitlementCode: e.target.value.toUpperCase() })} />
            </div>
            <div className="space-y-1">
              <Label htmlFor="end-name" required>{c.colName}</Label>
              <Input id="end-name" value={form.name} onChange={(e) => setForm((f) => f && { ...f, name: e.target.value })} />
            </div>
            <div className="space-y-1">
              <Label required>{c.colTypes}</Label>
              <div className="flex flex-wrap gap-3">
                {(types.data ?? []).map((t) => {
                  const code = t.draft!.typeCode!;
                  const off = !!selectedDep && !selectedDep.allowedBusinessTypes?.includes(code);
                  return (
                    <CheckboxField key={code} label={`${t.draft?.name} (${code})`} disabled={off} checked={form.allowedBusinessTypes.includes(code)}
                      onChange={(v) => setForm((f) => f && { ...f, allowedBusinessTypes: v === true ? [...f.allowedBusinessTypes, code] : f.allowedBusinessTypes.filter((x) => x !== code) })} />
                  );
                })}
              </div>
            </div>
            <div className="space-y-1">
              <Label htmlFor="end-release">{c.colRelease}</Label>
              <Select id="end-release" className="w-full" value={form.releaseStatus}
                onChange={(e) => setForm((f) => f && { ...f, releaseStatus: e.target.value as MallReleaseStatus })}>
                <option value="PLANNED">{c.releasePlanned}</option>
                <option value="VERIFIED" disabled={!form.deploymentNo}>{c.releaseVerified}</option>
                <option value="RETIRED">{c.releaseRetired}</option>
              </Select>
            </div>
            <div className="space-y-1">
              <Label htmlFor="end-scope">{c.fieldScope}</Label>
              <Select id="end-scope" className="w-full" value={form.scope} onChange={(e) => setForm((f) => f && { ...f, scope: e.target.value as MallEndScope })}>
                <option value="STORE">{c.scopeStore}</option>
                <option value="SYSTEM">{c.scopeSystem}</option>
              </Select>
            </div>
            <div className="flex flex-wrap gap-4">
              <CheckboxField label={c.endBootstrap} checked={form.bootstrapRequired} onChange={(v) => setForm((f) => f && { ...f, bootstrapRequired: v === true })} />
              <CheckboxField label={c.endSaleEnabled} checked={form.saleEnabled} onChange={(v) => setForm((f) => f && { ...f, saleEnabled: v === true })} />
              <CheckboxField label={c.enabledOn} checked={form.enabled} onChange={(v) => setForm((f) => f && { ...f, enabled: v === true })} />
            </div>
            <div className="space-y-1">
              <Label htmlFor="end-reason" required>{c.fieldReason}</Label>
              <Textarea id="end-reason" value={form.reason} placeholder={c.reasonPh} onChange={(v) => setForm((f) => f && { ...f, reason: v })} />
            </div>
          </div>
        )}
      </Drawer>
    </section>
  );
}
