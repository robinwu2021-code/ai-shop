"use client";

// 套餐档位的草稿与停售，以及按行业整体发布。
// 已发布的版本只读 —— 要改就起一个新草稿再发布，已落单的订单仍按它下单时的快照。
import * as React from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { mallPlanTiers } from "@/lib/commerce-plan-tiers";
import type { MallPlanTier, MallPlanVersionView } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { CheckboxField } from "@/components/ui/checkbox";
import { DataTable } from "@/components/ui/data-table";
import { Drawer } from "@/components/ui/drawer";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { SectionHeader } from "@/components/ui/section-header";
import { StatusBadge } from "@/components/ui/status-badge";
import { Textarea } from "@/components/ui/textarea";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { newOpNo, saleMap, showErr, versionMap, type MallCopy } from "./shared";
import { useInvalidateCatalog } from "./catalog-refresh";

interface PlanForm {
  planNo: string; tier: MallPlanTier; typeCode: string; planVersionNo: string | null; displayName: string; summary: string;
  entitlementCodes: string[]; policyVersion: string; expectedVersion: number; reason: string;
}

export function PlansSection({ c, canEdit, canPublish }: { c: MallCopy; canEdit: boolean; canPublish: boolean }) {
  const catalog = useQuery({ queryKey: ["mall-catalog"], queryFn: () => api.mallCatalog() });
  const defs = useQuery({ queryKey: ["mall-plan-defs"], queryFn: () => api.mallPlanDefinitions() });
  const invalidate = useInvalidateCatalog();
  const { confirm, dialog } = useConfirm();
  const types = catalog.data?.businessTypes ?? [];
  const [type, setType] = React.useState("");
  const typeCode = type || types[0]?.draft?.typeCode || "";
  const [form, setForm] = React.useState<PlanForm | null>(null);

  const typeDefs = (defs.data ?? []).filter((d) => d.typeCode === typeCode);
  const versionsOf = (planNo?: string) => (catalog.data?.planVersions ?? []).filter((v) => v.draft?.planNo === planNo)
    .sort((a, b) => (b.revision ?? 0) - (a.revision ?? 0));
  const ends = catalog.data?.businessEnds ?? [];

  const save = useMutation({
    mutationFn: (f: PlanForm) => api.saveMallPlanVersion(f.planNo, {
      planVersionNo: f.planVersionNo, typeCode: f.typeCode, tier: f.tier, displayName: f.displayName.trim(),
      summary: f.summary.trim() || null, entitlementCodes: f.entitlementCodes, policyVersion: f.policyVersion.trim(),
      expectedVersion: f.expectedVersion, reason: f.reason.trim(),
    }),
    onSuccess: () => { invalidate(); setForm(null); notify.success(c.toastSaved); },
  });

  const openDraft = (planNo: string, tier: MallPlanTier, from?: MallPlanVersionView) => {
    const editing = from && from.status === "DRAFT";
    setForm({ planNo, tier, typeCode, planVersionNo: editing ? from!.draft!.planVersionNo! : null,
      displayName: from?.draft?.displayName ?? "", summary: from?.draft?.summary ?? "", entitlementCodes: from?.draft?.entitlementCodes ?? [],
      policyVersion: from?.draft?.policyVersion ?? "", expectedVersion: editing ? from!.version! : 0, reason: "" });
  };

  const stop = (planNo: string, version: number) => confirm({
    title: c.planStopTitle, desc: c.planStopDesc, danger: true, requireReason: true,
    action: (reason) => api.stopMallPlanSale(planNo, { operationNo: newOpNo("STOP"), expectedVersion: version, reason })
      .then(() => { invalidate(); notify.success(c.toastStopped); }),
  });

  const valid = form && form.displayName.trim() && form.policyVersion.trim() && form.reason.trim() && form.entitlementCodes.length > 0;
  return (
    <section>
      <SectionHeader title={c.secPlans} desc={c.secPlansDesc}
        summary={
          <span className="flex items-center gap-2">
            <label htmlFor="plan-type" className="txt-label text-muted-foreground">{c.colType}</label>
            <Select id="plan-type" value={typeCode} onChange={(e) => setType(e.target.value)}>
              {types.map((t) => <option key={t.draft?.typeCode} value={t.draft?.typeCode}>{t.draft?.name} ({t.draft?.typeCode})</option>)}
            </Select>
          </span>
        } />
      {catalog.error ? (
        <DataTable columns={[]} rows={undefined} error={showErr(catalog.error)} onRetry={() => catalog.refetch()} rowKey={() => ""} empty={c.plansEmpty} />
      ) : (
        <div className="grid gap-3 lg:grid-cols-3">
          {mallPlanTiers(typeCode).map((tier) => {
            const def = typeDefs.find((d) => d.tier === tier);
            const versions = versionsOf(def?.planNo);
            return (
              <div key={tier} className="rounded-card border border-border bg-card p-4">
                <div className="mb-2 flex items-center justify-between gap-2">
                  <span className="txt-strong">{tier}</span>
                  {def && <StatusBadge map={saleMap(c)} value={def.saleStatus ?? ""} />}
                </div>
                {!def ? <p className="txt-caption text-muted-foreground">{c.planNoDef}</p> : (
                  <>
                    <p className="txt-caption text-muted-foreground">
                      {fill(c.planCurrent, { v: def.currentVersionNo ?? c.planNone })}
                    </p>
                    <ul className="my-3 space-y-2">
                      {versions.length === 0 && <li className="txt-caption text-muted-foreground">{c.planNoVersions}</li>}
                      {versions.map((v) => (
                        <li key={v.draft?.planVersionNo} className="rounded-control border border-border p-2">
                          <div className="flex items-center justify-between gap-2">
                            <code className="txt-caption">{v.draft?.planVersionNo}</code>
                            <StatusBadge map={versionMap(c)} value={v.status ?? ""} />
                          </div>
                          <div className="txt-body">{v.draft?.displayName}</div>
                          <div className="txt-caption text-muted-foreground">{(v.draft?.entitlementCodes ?? []).join(" · ")}</div>
                          {canEdit && (
                            <Button size="sm" variant="ghost" className="mt-1" onClick={() => openDraft(def.planNo!, tier, v)}>
                              {v.status === "DRAFT" ? c.btnEditDraft : c.btnCopyToDraft}
                            </Button>
                          )}
                        </li>
                      ))}
                    </ul>
                    <span className="flex flex-wrap gap-2">
                      {canEdit && <Button size="sm" variant="outline" onClick={() => openDraft(def.planNo!, tier)}>{c.btnNewDraft}</Button>}
                      {canPublish && def.saleStatus === "ON_SALE" && (
                        <Button size="sm" variant="outline" onClick={() => stop(def.planNo!, def.version!)}>{c.btnStopSale}</Button>
                      )}
                    </span>
                  </>
                )}
              </div>
            );
          })}
        </div>
      )}

      {typeCode && <PublishCard key={typeCode} c={c} typeCode={typeCode} canPublish={canPublish} />}

      <Drawer open={!!form} onOpenChange={(o) => !o && setForm(null)} width="w-[520px]"
        title={form ? fill(form.planVersionNo ? c.planEditTitle : c.planNewTitle, { plan: form.planNo }) : ""}
        footer={<Button disabled={!valid} loading={save.isPending} onClick={() => form && save.mutate(form)}>{c.btnSaveDraft}</Button>}>
        {form && (
          <div className="space-y-3">
            <Notice tone="info">{c.planDraftNotice}</Notice>
            <div className="space-y-1">
              <Label htmlFor="pl-name" required>{c.fieldDisplayName}</Label>
              <Input id="pl-name" value={form.displayName} onChange={(e) => setForm((f) => f && { ...f, displayName: e.target.value })} />
            </div>
            <div className="space-y-1">
              <Label htmlFor="pl-summary">{c.fieldSummary}</Label>
              <Textarea id="pl-summary" value={form.summary} onChange={(v) => setForm((f) => f && { ...f, summary: v })} />
            </div>
            <div className="space-y-1">
              <Label required>{c.fieldEntitlements}</Label>
              <p className="txt-caption text-muted-foreground">{c.planSupersetHint}</p>
              <div className="flex flex-wrap gap-3">
                {ends.filter((e) => e.draft?.allowedBusinessTypes?.includes(form.typeCode)).map((e) => {
                  const code = e.draft!.entitlementCode!;
                  return (
                    <CheckboxField key={code} label={`${e.draft?.name} (${code})${e.draft?.bootstrapRequired ? c.planBootstrapMark : ""}`}
                      checked={form.entitlementCodes.includes(code)}
                      onChange={(v) => setForm((f) => f && { ...f, entitlementCodes: v === true ? [...f.entitlementCodes, code] : f.entitlementCodes.filter((x) => x !== code) })} />
                  );
                })}
              </div>
            </div>
            <div className="space-y-1">
              <Label htmlFor="pl-policy" required>{c.fieldPolicyVersion}</Label>
              <Input id="pl-policy" value={form.policyVersion} onChange={(e) => setForm((f) => f && { ...f, policyVersion: e.target.value })} />
            </div>
            <div className="space-y-1">
              <Label htmlFor="pl-reason" required>{c.fieldReason}</Label>
              <Textarea id="pl-reason" value={form.reason} placeholder={c.reasonPh} onChange={(v) => setForm((f) => f && { ...f, reason: v })} />
            </div>
          </div>
        )}
      </Drawer>
      {dialog}
    </section>
  );
}

/** 行业发布：所选档位与候选 SKU 一起冻结，乐观锁来自当前目录回读。 */
function PublishCard({ c, typeCode, canPublish }: { c: MallCopy; typeCode: string; canPublish: boolean }) {
  const catalog = useQuery({ queryKey: ["mall-catalog"], queryFn: () => api.mallCatalog() });
  const invalidate = useInvalidateCatalog();
  const { confirm, dialog, dismiss } = useConfirm();
  const [picked, setPicked] = React.useState<Partial<Record<MallPlanTier, string>>>({});
  const [skus, setSkus] = React.useState<string[]>([]);
  const [opNo, setOpNo] = React.useState(() => newOpNo("PUB"));

  const data = catalog.data;
  const defs = (data?.planDefinitions ?? []).filter((d) => d.typeCode === typeCode);

  const versions = (tier: MallPlanTier) => (data?.planVersions ?? []).filter((v) => v.draft?.typeCode === typeCode && v.draft?.tier === tier);
  const tiers = mallPlanTiers(typeCode);
  const chosen = Object.fromEntries(tiers.map((tier) => [
    tier, picked[tier] || defs.find((d) => d.tier === tier)?.currentVersionNo || "",
  ]));
  const { FREE: free, BASE: base, PRO: pro, GROWTH: growth, CHAIN: chain } = chosen;
  const selectedVersionNos = new Set(Object.values(chosen).filter(Boolean));
  const selectedPlans = [...selectedVersionNos].map((no) =>
    data?.planVersions?.find((v) => v.draft?.planVersionNo === no));
  const candidates = (data?.skuVersions ?? []).filter((v) => {
    if (!v.draft?.allowedBusinessTypes?.includes(typeCode)) return false;
    const planComponents = v.draft.components?.filter((component) => component.kind === "PLAN") ?? [];
    return planComponents.length > 0 && planComponents.every((component) => selectedVersionNos.has(component.planVersionNo ?? ""));
  });
  const selectedSkus = skus.filter((no) => candidates.some((v) => v.draft?.skuVersionNo === no));
  const payment = typeCode === "PAYMENT";
  const requiresNewTiers = payment || Boolean(base || growth);
  const requiredTiers = requiresNewTiers ? tiers : tiers.filter((tier) => tier !== "BASE" && tier !== "GROWTH");
  const expectedCatalog = data?.businessTypes?.find((t) => t.draft?.typeCode === typeCode)?.catalogVersion;

  if (!canPublish) return null;

  const publish = () => confirm({
    title: c.publishTitle, desc: fill(c.publishDesc, { type: typeCode }), requireReason: true,
    action: (reason) => {
      const pv = Object.fromEntries(selectedPlans.map((v) => [v!.draft!.planVersionNo!, v!.version!]));
      const selectedDefs = defs.filter((d) => d.tier && chosen[d.tier]);
      const sv = Object.fromEntries(selectedSkus.map((no) => [no, data!.skuVersions!.find((v) => v.draft?.skuVersionNo === no)!.version!]));
      const sd = Object.fromEntries(selectedSkus.map((no) => {
        const skuNo = data!.skuVersions!.find((v) => v.draft?.skuVersionNo === no)!.draft!.skuNo!;
        return [skuNo, data!.skuDefinitions!.find((d) => d.skuNo === skuNo)!.version!];
      }));
      return api.publishMallIndustry(typeCode, {
        operationNo: opNo, freePlanVersionNo: free!,
        ...(base && { basePlanVersionNo: base }),
        ...(growth && { growthPlanVersionNo: growth }),
        ...(!payment && { proPlanVersionNo: pro!, chainPlanVersionNo: chain! }),
        candidateSkuVersionNos: selectedSkus, expectedCatalogVersion: expectedCatalog!, expectedPlanVersions: pv, expectedSkuVersions: sv,
        expectedPlanDefinitionVersions: Object.fromEntries(selectedDefs.map((d) => [d.planNo!, d.version!])), expectedSkuDefinitionVersions: sd, reason,
      }).then((r) => {
        setOpNo(newOpNo("PUB"));
        invalidate();
        notify.success(fill(c.toastPublished, { v: r.catalogVersion ?? "—" }));
      }).catch((error) => {
        invalidate();
        if (error instanceof Error && error.message === "VERSION_CONFLICT") {
          dismiss();
          setOpNo(newOpNo("PUB"));
        }
        throw error;
      });
    },
  });

  const ready = requiredTiers.every((tier) => chosen[tier]) && selectedPlans.every(Boolean)
    && expectedCatalog !== undefined && Number.isInteger(expectedCatalog) && !catalog.isFetching;
  return (
    <div className="mt-4 rounded-card border border-border bg-card p-4">
      <SectionHeader title={c.secPublish} desc={c.secPublishDesc} />
      <div className="grid gap-3 md:grid-cols-3">
        {tiers.map((tier) => (
          <div key={tier} className="space-y-1">
            <Label htmlFor={`pub-${tier}`} required={requiredTiers.includes(tier)}>{tier}</Label>
            <Select id={`pub-${tier}`} className="w-full" value={chosen[tier]}
              onChange={(e) => setPicked((p) => ({ ...p, [tier]: e.target.value }))}>
              <option value="">{c.pickVersion}</option>
              {versions(tier).map((v) => (
                <option key={v.draft?.planVersionNo} value={v.draft?.planVersionNo}>
                  {v.draft?.displayName} · {v.draft?.planVersionNo} · {v.status === "PUBLISHED" ? c.verPublished : c.verDraft}
                </option>
              ))}
            </Select>
          </div>
        ))}
      </div>
      <div className="mt-3 space-y-1">
        <Label>{c.fieldCandidateSkus}</Label>
        {candidates.length === 0 ? <p className="txt-caption text-muted-foreground">{c.noCandidateSkus}</p> : (
          <div className="flex flex-wrap gap-3">
            {candidates.map((v) => {
              const no = v.draft!.skuVersionNo!;
              return (
                <CheckboxField key={no} label={`${v.draft?.title} (${no} · ${v.status === "PUBLISHED" ? c.verPublished : c.verDraft})`}
                  checked={skus.includes(no)} onChange={(x) => setSkus((s) => x === true ? [...s, no] : s.filter((y) => y !== no))} />
              );
            })}
          </div>
        )}
      </div>
      <div className="mt-3 space-y-1">
        <Label>{c.fieldCatalogVersion}</Label>
        <p data-testid="catalog-version" className="txt-body">{expectedCatalog ?? "—"}</p>
        <p className="txt-caption text-muted-foreground">{c.catalogVersionNotice}</p>
      </div>
      <div className="mt-4 flex justify-end">
        <Button disabled={!ready} onClick={publish}>{c.btnPublishIndustry}</Button>
      </div>
      {dialog}
    </div>
  );
}
