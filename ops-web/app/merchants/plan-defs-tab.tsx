"use client";

// 档位定义（M8 从「主体套餐」拆出来的那一半）。核心表：档位定义，一档一行。
//
// **与「增值包授予」是两类职责**：这一页改的是档位本身（`planDefs` / `savePlanDef`），
// 一年动几次，是产品决策；隔壁那一页是「给某家开哪个档」（`grantPlan` /
// `overridePlanQuota`），天天在做。混在一屏里，前者会被后者的噪声淹没 ——
// 而它是分层（FREE/PRO/CHAIN）落地前必须先理清的地基。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import type { PlanDef } from "@/lib/types";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { CheckboxField } from "@/components/ui/checkbox";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import type { MerchantsCopy as Copy } from "./copy";

type PlanDefEdit = Parameters<typeof api.savePlanDef>[0];

/** 保存是整行提交：启停时其余几项要原样带回去 */
const editOf = (d: PlanDef): PlanDefEdit => ({
  planCode: d.planCode, storeQuota: d.storeQuota, staffQuota: d.staffQuota,
  crossStoreStats: d.crossStoreStats, trialDays: d.trialDays, enabled: d.enabled,
});

export function PlanDefsTab({ c }: { c: Copy }) {
  const qc = useQueryClient();
  // 与拆分前同一个码，不新造 —— 改档位定义本来就走 system:param:update
  const canEdit = useCan()("system:param:update");
  const { confirm, dialog } = useConfirm();
  const [editing, setEditing] = useState<PlanDef | null>(null);
  const defs = useQuery({ queryKey: ["plan-defs"], queryFn: () => api.planDefs() });

  const save = useMutation({
    mutationFn: (v: PlanDefEdit) => api.savePlanDef(v),
    onSuccess: () => {
      setEditing(null);
      qc.invalidateQueries({ queryKey: ["plan-defs"] });
      // 已订阅的额度**不会**跟着变，所以这里刻意不刷 merchant-plans ——
      // 刷了看不出变化，反而会让人以为是没生效
      notify.success(c.plToastDefSaved);
    },
  });

  /*
   * 二次确认，且**把「有几家在用」和「只影响新订阅」两句话放进弹窗里** ——
   * 改这一行影响的是这一档之后的所有新订阅，而界面上它长得和改一个普通表单字段一样。
   * 这里也是唯一能把「已订阅的人不受影响」讲清楚的时机：
   * 不讲的话，运营改完会以为存量商家的额度也跟着变了，转头去给他们打电话。
   */
  const askSave = (d: PlanDef, v: PlanDefEdit) => void confirm({
    title: fill(c.plDefConfirmTitle, { name: d.name }),
    desc: fill(c.plDefConfirmDesc, { n: d.subscriberCount }),
    action: () => save.mutateAsync(v),
  });
  /** 停售只挡新授，**已订阅的照常用到到期** —— 那才是这个动作的语义 */
  const askToggle = (d: PlanDef) => void confirm({
    title: fill(d.enabled ? c.plDefRetireTitle : c.plDefResumeTitle, { name: d.name }),
    desc: fill(c.plDefConfirmDesc, { n: d.subscriberCount }),
    danger: d.enabled,
    action: () => save.mutateAsync({ ...editOf(d), enabled: !d.enabled }),
  });

  const columns: Column<PlanDef>[] = [
    { header: c.plDefCol, cell: (d) => `${d.name}（${d.planCode}）` },
    { header: c.plDefColStore, cell: (d) => d.storeQuota, numeric: true, align: "start" },
    { header: c.plDefColStaff, cell: (d) => d.staffQuota, numeric: true, align: "start" },
    { header: c.plDefColCross, cell: (d) => (d.crossStoreStats ? "✓" : "-") },
    { header: c.plDefColTrial, cell: (d) => d.trialDays, numeric: true, align: "start" },
    // 「在用」是「只影响之后新订阅的人」那句话的具体量。
    // 不显示这个数，改档位的人只能凭感觉判断影响面
    { header: c.plDefColSubs, cell: (d) => d.subscriberCount, numeric: true, align: "start" },
    {
      header: c.plDefColEnabled,
      cell: (d) => (d.enabled ? <Badge tone="success">{c.plDefEnabled}</Badge> : <Badge tone="muted">{c.plDefRetired}</Badge>),
    },
    {
      header: c.plColActions,
      cell: (d) => (canEdit ? (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setEditing(d)}>{c.plDefEdit}</Button>
          <RowActions actions={[{ label: d.enabled ? c.plDefRetire : c.plDefResume, danger: d.enabled, onSelect: () => askToggle(d) }]} />
        </div>
      ) : null),
    },
  ];

  return (
    <>
      {!canEdit && <ReadOnlyNotice what={c.plReadOnlyDef} perm="system:param:update" className="mb-3" />}
      <DataTable columns={columns} rows={defs.data} loading={defs.isLoading} error={defs.error} onRetry={() => defs.refetch()}
                 rowKey={(d) => d.planCode} empty={c.plDefsEmpty} />
      {editing && (
        <PlanDefDialog key={editing.planCode} c={c} def={editing} saving={save.isPending}
                       onClose={() => setEditing(null)} onSubmit={(v) => askSave(editing, v)} />
      )}
      {dialog}
    </>
  );
}

function PlanDefDialog({ c, def, saving, onClose, onSubmit }: {
  c: Copy; def: PlanDef; saving: boolean; onClose: () => void; onSubmit: (v: PlanDefEdit) => void;
}) {
  const [storeQuota, setStoreQuota] = useState(String(def.storeQuota));
  const [staffQuota, setStaffQuota] = useState(String(def.staffQuota));
  const [crossStoreStats, setCross] = useState(def.crossStoreStats);
  const [trialDays, setTrialDays] = useState(String(def.trialDays));
  return (
    <FormDialog open title={fill(c.plDefEditTitle, { name: def.name })} desc={def.planCode} onClose={onClose}
      submitText={c.plBtnDefSave} submitting={saving} disabled={Number(storeQuota) < 1}
      onSubmit={() => onSubmit({
        planCode: def.planCode,
        storeQuota: Number(storeQuota), staffQuota: Number(staffQuota),
        crossStoreStats, trialDays: Number(trialDays), enabled: def.enabled,
      })}>
      <div className="space-y-1">
        <Label htmlFor="pd-store" required>{c.plDefColStore}</Label>
        <Input id="pd-store" type="number" min={1} value={storeQuota} onChange={(e) => setStoreQuota(e.target.value)} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="pd-staff">{c.plDefColStaff}</Label>
        <Input id="pd-staff" type="number" min={1} value={staffQuota} onChange={(e) => setStaffQuota(e.target.value)} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="pd-trial">{c.plDefColTrial}</Label>
        <Input id="pd-trial" type="number" min={0} value={trialDays} onChange={(e) => setTrialDays(e.target.value)} />
      </div>
      <CheckboxField label={c.plDefColCross} checked={crossStoreStats} onChange={(v) => setCross(v === true)} />
    </FormDialog>
  );
}
