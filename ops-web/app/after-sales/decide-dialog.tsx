"use client";

// 平台裁决。责任判定（P-6.1.4）**不单独成页也不单独成弹窗**：判了责任才谈得上赔付归属，
// 拆开会出现「裁决完了忘了判责」的空档 —— 所以退不退款、责任方、说明必须同一次提交。
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { AfterSale, Liability } from "@/lib/types";
import { FormDialog } from "@/components/ui/form-dialog";
import { Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import type { AfterSalesCopy } from "./copy";

export const liabilityOptions = (c: AfterSalesCopy): { value: Liability; label: string; hint: string }[] => [
  { value: "MERCHANT", label: c.liabMerchant, hint: c.liabMerchantHint },
  { value: "PICKUP", label: c.liabPickup, hint: c.liabPickupHint },
  { value: "PLATFORM", label: c.liabPlatform, hint: c.liabPlatformHint },
];

export function DecideDialog({ c, sale, onClose, onDone }: {
  c: AfterSalesCopy; sale: AfterSale; onClose: () => void; onDone: () => void;
}) {
  const qc = useQueryClient();
  const options = liabilityOptions(c);
  const [form, setForm] = useState<{ refund: boolean; liability: Liability; verdict: string }>(
    { refund: true, liability: sale.liability ?? "MERCHANT", verdict: sale.verdict ?? "" },
  );
  const decide = useMutation({
    mutationFn: () => api.decideAfterSale({ afterSaleNo: sale.afterSaleNo, ...form }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["after-sales"] });
      notify.success(c.toastDecided);
      onDone();
    },
  });
  return (
    <FormDialog open title={c.secDecide} desc={`${sale.documentNo ?? ""} · ${sale.merchantName}`} onClose={onClose}
      submitText={c.btnConfirmDecide} submitting={decide.isPending} disabled={!form.verdict.trim()}
      onSubmit={() => decide.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="as-refund" required>{c.fieldRefund}</Label>
        <Select id="as-refund" className="w-full" value={form.refund ? "1" : "0"}
          onChange={(e) => setForm((p) => ({ ...p, refund: e.target.value === "1" }))}>
          <option value="1">{c.refundYes}</option>
          <option value="0">{c.refundNo}</option>
        </Select>
        <p className="txt-caption text-muted-foreground">{c.refundAmountNote}</p>
      </div>
      <div className="space-y-1">
        <Label htmlFor="as-liab" required>{c.fieldLiability}</Label>
        <Select id="as-liab" className="w-full" value={form.liability}
          onChange={(e) => setForm((p) => ({ ...p, liability: e.target.value as Liability }))}>
          {options.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
        </Select>
        <p className="txt-caption text-muted-foreground">{options.find((o) => o.value === form.liability)?.hint}</p>
      </div>
      <div className="space-y-1">
        <Label htmlFor="as-verdict" required>{c.fieldVerdict}</Label>
        <Textarea id="as-verdict" value={form.verdict} onChange={(v) => setForm((p) => ({ ...p, verdict: v }))}
          placeholder={c.verdictPlaceholder} />
      </div>
    </FormDialog>
  );
}
