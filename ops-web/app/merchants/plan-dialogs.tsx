"use client";

// 对一家主体的订阅做的两件事，各一个弹窗：授予 / 延长、额度覆盖。
// 两者的「理由」都进审计；放在同一屏时输入框长得一样，容易填错段，所以分开。
import { useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { MerchantPlanRow, PlanDef } from "@/lib/types";
import { FilterSelect } from "@/components/ui/filter-select";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import type { MerchantsCopy as Copy } from "./copy";

interface Props { c: Copy; row: MerchantPlanRow; onClose: () => void; onSaved: (r: MerchantPlanRow) => void }

const planDesc = (r: MerchantPlanRow) => `${r.merchantName} · ${r.merchantNo}`;

export function PlanGrantDialog({ c, row, defs, onClose, onSaved }: Props & { defs: PlanDef[] }) {
  const [planCode, setPlanCode] = useState(row.planCode);
  const [months, setMonths] = useState("");
  const [reason, setReason] = useState("");
  const grant = useMutation({
    mutationFn: () => api.grantPlan({
      merchantNo: row.merchantNo, planCode,
      // 空 = 只补缴不延长（后端据此决定要不要刷新额度快照）
      months: months.trim() ? Number(months) : undefined,
      reason,
    }),
    onSuccess: (r) => { onSaved(r); notify.success(c.plToastGranted); },
  });
  return (
    <FormDialog open title={c.plSecGrant} desc={planDesc(row)} onClose={onClose} submitText={c.plBtnGrant}
      submitting={grant.isPending} disabled={!reason.trim() || !planCode} onSubmit={() => grant.mutate()}>
      <div className="space-y-1">
        <Label required>{c.plGrantPlan}</Label>
        <FilterSelect
          className="w-full" aria-label={c.plGrantPlan} value={planCode} allLabel={c.plGrantPlan}
          options={defs.filter((d) => d.enabled).map((d) => ({ value: d.planCode, label: c.plDefOption.replace("{name}", d.name).replace("{quota}", String(d.storeQuota)) }))}
          onChange={setPlanCode}
        />
      </div>
      <div className="space-y-1">
        <Label htmlFor="pl-months">{c.plGrantMonths}</Label>
        <Input id="pl-months" type="number" min={1} value={months} onChange={(e) => setMonths(e.target.value)} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="pl-grant-reason" required>{c.plGrantReason}</Label>
        <Input id="pl-grant-reason" placeholder={c.plGrantReasonPh} value={reason} onChange={(e) => setReason(e.target.value)} />
      </div>
    </FormDialog>
  );
}

export function PlanQuotaDialog({ c, row, onClose, onSaved }: Props) {
  const [storeQuota, setStoreQuota] = useState(String(row.storeQuota));
  const [staffQuota, setStaffQuota] = useState(String(row.staffQuota));
  const [reason, setReason] = useState("");
  const override = useMutation({
    mutationFn: () => api.overridePlanQuota({
      merchantNo: row.merchantNo,
      // 清空 = 回到档位快照，**不是设成 0** —— 后者会让这家一家店都开不了
      storeQuota: storeQuota.trim() ? Number(storeQuota) : null,
      staffQuota: staffQuota.trim() ? Number(staffQuota) : null,
      reason,
    }),
    onSuccess: (r) => { onSaved(r); notify.success(c.plToastQuota); },
  });
  return (
    <FormDialog open title={c.plSecQuota} desc={planDesc(row)} onClose={onClose} submitText={c.plBtnQuota}
      submitting={override.isPending} disabled={!reason.trim()} onSubmit={() => override.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="pl-store-quota">{c.plQuotaStore}</Label>
        <Input id="pl-store-quota" type="number" min={0} value={storeQuota} onChange={(e) => setStoreQuota(e.target.value)} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="pl-staff-quota">{c.plQuotaStaff}</Label>
        <Input id="pl-staff-quota" type="number" min={0} value={staffQuota} onChange={(e) => setStaffQuota(e.target.value)} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="pl-quota-reason" required>{c.plGrantReason}</Label>
        <Input id="pl-quota-reason" placeholder={c.plGrantReasonPh} value={reason} onChange={(e) => setReason(e.target.value)} />
      </div>
    </FormDialog>
  );
}
