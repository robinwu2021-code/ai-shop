"use client";

// 改代客限额（M6）。要平台参数权限 —— 客服不能给自己松绑。
import { majorToMinor, minorToMajor } from "@ai-shop/core/money";
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import type { OrdersCopy } from "./copy";

export function ProxyLimitDialog({ c, limit, onClose }: {
  c: OrdersCopy; limit: { maxAmountMinor: number; maxPerDay: number }; onClose: () => void;
}) {
  const qc = useQueryClient();
  const [form, setForm] = useState({ amount: String(minorToMajor(limit.maxAmountMinor)), perDay: String(limit.maxPerDay) });
  const save = useMutation({
    mutationFn: () => api.saveProxyLimit({
      maxAmountMinor: majorToMinor(form.amount),
      maxPerDay: Number(form.perDay),
    }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["proxy-limit"] });
      notify.success(c.toastLimitSaved);
      onClose();
    },
  });
  return (
    <FormDialog open title={c.limitEdit} onClose={onClose}
      submitText={c.save} submitting={save.isPending} onSubmit={() => save.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="px-limit-amount">{c.limitAmount}</Label>
        <Input id="px-limit-amount" className="w-full" value={form.amount}
          onChange={(e) => setForm((p) => ({ ...p, amount: e.target.value }))} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="px-limit-perday">{c.limitPerDay}</Label>
        <Input id="px-limit-perday" className="w-full" value={form.perDay}
          onChange={(e) => setForm((p) => ({ ...p, perDay: e.target.value }))} />
      </div>
      <p className="txt-caption text-muted-foreground">{c.limitHint}</p>
    </FormDialog>
  );
}
