"use client";

// 一家主体的销售报价：列表 → 新增 / 编辑，在同一个抽屉里切换（抽屉不叠抽屉）。
// 停止销售是单独的动作，走确认框；保存总是把报价设为在售（与原行为一致）。
import { minorToMajor } from "@ai-shop/core/money";
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { parseMajor } from "@/lib/commerce-money";
import type { EntityPlanOffer, EntityPlanOfferEdit } from "@/lib/entity-plan-purchase-types";
import { useI18n } from "@/lib/i18n";
import { useCopy } from "@/lib/use-copy";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Drawer } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { PLAN_PURCHASES_COPY } from "./plan-purchases-copy";

const EMPTY = { offerNo: "", skuVersionNo: "", planCode: "PRO", name: "", days: "30", price: "", currency: "TWD" };
type Form = typeof EMPTY;

const formOf = (o: EntityPlanOffer): Form => ({
  offerNo: o.offerNo, skuVersionNo: o.catalog?.skuVersionNo ?? "", planCode: o.planCode, name: o.name,
  days: String(o.days), price: String(minorToMajor(o.price.minor)), currency: o.price.currency,
});

/** 表单 → 保存命令；金额不成立或必填缺失时返回 null */
function commandOf(form: Form, version: number): EntityPlanOfferEdit | null {
  const minor = parseMajor(form.price, form.currency);
  if (!minor || Number(minor) <= 0 || !Number.isSafeInteger(Number(minor)) || !form.name.trim() || !form.offerNo.trim()) return null;
  return { ...form, expectedVersion: version, days: Number(form.days), price: { currency: form.currency, minor: Number(minor) }, enabled: true };
}

export function PlanOffersDrawer({ entityNo, entityName, onClose }: { entityNo: string; entityName: string; onClose: () => void }) {
  const c = useCopy(PLAN_PURCHASES_COPY);
  const { t } = useI18n();
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const [editing, setEditing] = useState<{ form: Form; source: EntityPlanOffer | null } | null>(null);
  const [invalid, setInvalid] = useState(false);
  const offers = useQuery({ queryKey: ["entity-plan-offers", entityNo], queryFn: () => api.entityPlanOffers(entityNo) });

  const save = useMutation({
    mutationFn: (v: EntityPlanOfferEdit) => api.saveEntityPlanOffer(entityNo, v),
    onSuccess: () => { void qc.invalidateQueries({ queryKey: ["entity-plan-offers", entityNo] }); setEditing(null); },
  });

  const open = (source: EntityPlanOffer | null) => { setInvalid(false); setEditing({ source, form: source ? formOf(source) : EMPTY }); };
  const submit = () => {
    if (!editing) return;
    const command = commandOf(editing.form, editing.source?.version ?? 0);
    setInvalid(!command);
    if (command) save.mutate(command);
  };
  const disable = (o: EntityPlanOffer) => void confirm({
    title: c.disable, desc: `${o.name} · ${o.offerNo}`, danger: true,
    action: () => save.mutateAsync({ ...formOf(o), expectedVersion: o.version, days: o.days, price: o.price, enabled: false }),
  });

  const set = (key: keyof Form, value: string) => setEditing((p) => p && { ...p, form: { ...p.form, [key]: value } });
  const field = (key: keyof Form, label: string, required = false) => (
    <div className="space-y-1">
      <Label htmlFor={`offer-${key}`} required={required}>{label}</Label>
      <Input id={`offer-${key}`} value={editing?.form[key] ?? ""} onChange={(e) => set(key, e.target.value)} />
    </div>
  );

  const columns: Column<EntityPlanOffer>[] = [
    { header: c.offerNo, cell: (o) => <code>{o.offerNo}</code> },
    { header: c.name, cell: (o) => o.name },
    { header: c.price, numeric: true, cell: (o) => `${o.price.currency} ${minorToMajor(o.price.minor)}` },
    { header: c.quota, cell: (o) => `${o.storeQuota}/${o.staffQuota}` },
    { header: c.status, cell: (o) => <Badge tone={o.enabled ? "success" : "muted"}>{o.enabled ? c.enabled : c.disabled}</Badge> },
    {
      header: c.actions,
      cell: (o) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => open(o)}>{c.edit}</Button>
          <RowActions actions={[o.enabled && { label: c.disable, danger: true, onSelect: () => disable(o) }]} />
        </div>
      ),
    },
  ];

  return (
    <Drawer
      open onOpenChange={(o) => !o && !save.isPending && onClose()} width="w-[720px]"
      title={!editing ? c.offers : editing.source ? c.editOffer : c.newOffer} desc={`${entityName} · ${entityNo}`}
      footer={editing ? (
        <>
          <Button variant="outline" disabled={save.isPending} onClick={() => setEditing(null)}>{t("common.cancel")}</Button>
          <Button loading={save.isPending} onClick={submit}>{c.save}</Button>
        </>
      ) : <Button onClick={() => open(null)}>{c.newOffer}</Button>}
    >
      {editing ? (
        <div className="space-y-3">
          <p className="txt-caption text-muted-foreground">{c.saveHint}</p>
          {field("offerNo", c.offerNo, true)}
          {field("skuVersionNo", c.skuVersion)}
          {editing.source?.catalog && <p className="txt-caption">{c.entitlements} · {editing.source.catalog.entitlementCodes.join(", ")}</p>}
          {field("name", c.name, true)}
          <div className="space-y-1">
            <Label htmlFor="offer-plan">{c.plan}</Label>
            <Select id="offer-plan" value={editing.form.planCode} onChange={(e) => set("planCode", e.target.value)}><option>PRO</option><option>CHAIN</option></Select>
          </div>
          {field("days", c.days)}
          <div className="space-y-1">
            <Label htmlFor="offer-currency">{c.currency}</Label>
            <Select id="offer-currency" value={editing.form.currency} onChange={(e) => set("currency", e.target.value)}><option>TWD</option><option>CNY</option></Select>
          </div>
          {field("price", c.price, true)}
          {invalid && <p role="alert" className="txt-body text-destructive">{c.offerInvalid}</p>}
        </div>
      ) : (
        <DataTable columns={columns} rows={offers.data} loading={offers.isLoading} error={offers.error}
                   onRetry={() => offers.refetch()} rowKey={(o) => o.offerNo} empty={c.offersEmpty} />
      )}
      {dialog}
    </Drawer>
  );
}
