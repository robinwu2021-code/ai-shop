"use client";

// 用保证金抵扣欠款（人工）。动的是商家本金，金额与原因缺一不可。
import { useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { useResendCommand } from "@/lib/pending-command";
import { money, yuanToMinor } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import type { FinanceCopy } from "./copy";

interface Offset { requestNo: string; amountMinor: number; reason: string }

/**
 * 按钮与弹窗放一起：上一次抵扣结果不明时，欠款可能已经清零，按钮仍要在，否则那一次没处收尾。
 *
 * 请求号先存进浏览器再发。后端同号不会再扣，但**改了金额也照样返回成功**，
 * 所以结果不明时只能原样再提交，不能改内容。
 */
export function DebtOffsetAction({ c, entityNo, balanceMinor, storageKey }: {
  c: FinanceCopy; entityNo: string; balanceMinor: number; storageKey: string;
}) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const [open, setOpen] = useState(false);
  const [form, setForm] = useState({ amount: "", reason: "" });
  const minor = yuanToMinor(form.amount);
  const offset = useResendCommand<Offset, unknown>(storageKey, {
    send: (o) => api.offsetDebtByDeposit(entityNo, o.amountMinor, o.reason, o.requestNo),
    onDone: () => {
      qc.invalidateQueries({ queryKey: ["merchant-debt"] });
      notify.success(c.dbToastOffset);
      setForm({ amount: "", reason: "" });
      setOpen(false);
    },
  });
  const { pending } = offset;
  if (balanceMinor <= 0 && !pending) return null;
  return (<>
    <Button size="sm" className="ms-auto" variant={pending ? "outline" : "default"} onClick={() => setOpen(true)}>{pending ? t("pending.resend") : c.dbOffsetTitle}</Button>
    <FormDialog open={open} title={c.dbOffsetTitle} desc={entityNo} onClose={() => setOpen(false)} danger
      submitText={pending ? t("pending.resend") : c.dbOffsetSubmit} submitting={offset.sending}
      disabled={!pending && (!minor || !form.reason.trim())}
      onSubmit={() => (pending ? offset.resend() : offset.submit(() => ({ requestNo: crypto.randomUUID(), amountMinor: minor!, reason: form.reason })))}>
      {/*
        这段说明不能省：它是**人工而非自动**的理由。
        写清楚之后，下一个人才不会顺手把它接进自动追偿链路。
      */}
      <p className="txt-body text-muted-foreground">{c.dbOffsetWhy}</p>
      {offset.notSaved && <Notice tone="danger">{t("pending.notSaved")}</Notice>}
      {pending ? <Notice tone="warning"><p>{t("pending.unknown")}</p><p>{money(pending.amountMinor)} · {pending.reason}</p></Notice> : <>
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
      </>}
    </FormDialog>
  </>);
}
