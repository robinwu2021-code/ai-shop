"use client";

// 用保证金抵扣欠款（人工）。动的是商家本金，金额与原因缺一不可。
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { yuanToMinor } from "@/lib/utils";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import type { FinanceCopy } from "./copy";

export function DebtOffsetDialog({ c, entityNo, idempotencyKey, onClose, onDone }: {
  c: FinanceCopy; entityNo: string; idempotencyKey: string; onClose: () => void; onDone: () => void;
}) {
  const qc = useQueryClient();
  const [form, setForm] = useState({ amount: "", reason: "" });
  const minor = yuanToMinor(form.amount);
  const offset = useMutation({
    mutationFn: (amountMinor: number) => api.offsetDebtByDeposit(entityNo, amountMinor, form.reason, idempotencyKey),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["merchant-debt"] });
      notify.success(c.dbToastOffset);
      onDone();
    },
  });
  return (
    <FormDialog open title={c.dbOffsetTitle} desc={entityNo} onClose={onClose} danger
      submitText={c.dbOffsetSubmit} submitting={offset.isPending}
      disabled={!minor || !form.reason.trim()} onSubmit={() => minor && offset.mutate(minor)}>
      {/*
        这段说明不能省：它是**人工而非自动**的理由。
        写清楚之后，下一个人才不会顺手把它接进自动追偿链路。
      */}
      <p className="txt-body text-muted-foreground">{c.dbOffsetWhy}</p>
      <div className="space-y-1">
        <Label htmlFor="offset-amount" required>{c.dbOffsetAmount}</Label>
        <Input id="offset-amount" className="w-full" inputMode="decimal" value={form.amount} placeholder={c.dbOffsetAmountPh}
          onChange={(e) => setForm((p) => ({ ...p, amount: e.target.value }))} />
        <p className="txt-caption text-muted-foreground">{c.dbOffsetCapHint}</p>
      </div>
      <div className="space-y-1">
        <Label htmlFor="offset-reason" required>{c.dbOffsetReason}</Label>
        <Input id="offset-reason" className="w-full" value={form.reason} placeholder={c.dbOffsetReasonPh}
          onChange={(e) => setForm((p) => ({ ...p, reason: e.target.value }))} />
      </div>
    </FormDialog>
  );
}
