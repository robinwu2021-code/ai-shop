"use client";

// 准入页的两个填写弹窗：记一笔保证金、设一个收款号的额度。
import { majorToMinor } from "@ai-shop/core/money";
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { useResendCommand } from "@/lib/pending-command";
import { money, yuanToMinor } from "@/lib/utils";
import type { DepositTxnType, PayQuota } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { FilterSelect } from "@/components/ui/filter-select";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import type { MerchantsCopy as Copy } from "./copy";

/** 文案表是扁平的 Record<string,string>，枚举到文案的映射在组件里拼。 */
export const depositTxnLabel = (c: Copy): Record<DepositTxnType, string> => ({
  PAY: c.adTxnPay, REFUND: c.adTxnRefund, FREEZE: c.adTxnFreeze,
  UNFREEZE: c.adTxnUnfreeze, DEDUCT: c.adTxnDeduct,
});

const TXN_TYPES: DepositTxnType[] = ["PAY", "REFUND", "FREEZE", "UNFREEZE", "DEDUCT"];

interface DepositTxnCommand { txnType: DepositTxnType; amountMinor: number; reason?: string; requestNo: string }

/**
 * 记一笔保证金。请求号先存进浏览器再发，按操作员与商家分开。
 *
 * 换一个号重发就会多记一笔；同号重发不会，但**改了内容也照样返回成功**，
 * 所以结果不明时只能原样再提交，不能改内容。
 */
export function DepositTxnAction({ c, merchantNo, storageKey }: { c: Copy; merchantNo: string; storageKey: string }) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const label = depositTxnLabel(c);
  const [open, setOpen] = useState(false);
  const [txnType, setTxnType] = useState<DepositTxnType>("PAY");
  const [amount, setAmount] = useState("");
  const [reason, setReason] = useState("");
  // 界面按元收，接口按分（与下面的额度弹窗同一口径）
  const minor = yuanToMinor(amount);
  const txn = useResendCommand<DepositTxnCommand, unknown>(storageKey, {
    send: (command) => api.addDepositTxn({ merchantNo, ...command }),
    onDone: () => {
      qc.invalidateQueries({ queryKey: ["deposit", merchantNo] });
      qc.invalidateQueries({ queryKey: ["deposit-txns", merchantNo] });
      notify.success(c.adToastTxnAdded);
      setTxnType("PAY"); setAmount(""); setReason("");
      setOpen(false);
    },
  });
  const { pending } = txn;
  const submit = () => (pending ? txn.resend() : txn.submit(() => ({
    txnType,
    // 方向由类型决定，**退还与扣划都是负的**。后端也按类型校验符号，这里是第一道
    amountMinor: txnType === "DEDUCT" || txnType === "REFUND" ? -minor! : minor!,
    reason: reason || undefined,
    requestNo: crypto.randomUUID(),
  })));
  return (<>
    {pending && !open && <Notice className="mt-4" tone="warning">{t("pending.unknown")}</Notice>}
    <Button className="mt-4" onClick={() => setOpen(true)}>{c.adAddTxn}</Button>
    <FormDialog open={open} title={c.adAddTxn} desc={merchantNo} onClose={() => setOpen(false)} submitText={pending ? t("pending.resend") : c.adTxnSubmit}
      danger={(pending?.txnType ?? txnType) === "DEDUCT"} submitting={txn.sending} disabled={!pending && !minor} onSubmit={submit}>
      {txn.notSaved && <Notice tone="danger">{t("pending.notSaved")}</Notice>}
      {pending ? <Notice tone="warning"><p>{t("pending.unknown")}</p><p>{[label[pending.txnType], money(pending.amountMinor), pending.reason].filter(Boolean).join(" · ")}</p></Notice> : <>
      <div className="space-y-1">
        <Label required>{c.adColTxnType}</Label>
        <FilterSelect
          className="w-full" aria-label={c.adColTxnType} value={txnType}
          onChange={(v) => setTxnType(v as DepositTxnType)}
          options={TXN_TYPES.map((t) => ({ value: t, label: label[t] }))}
        />
      </div>
      <div className="space-y-1">
        <Label htmlFor="ad-amount" required>{c.adFieldAmount}</Label>
        <Input id="ad-amount" inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="ad-reason">{c.adFieldReason}</Label>
        <Input id="ad-reason" value={reason} onChange={(e) => setReason(e.target.value)} />
      </div>
      </>}
    </FormDialog>
  </>);
}

export function PayQuotaDialog({ c, merchantNo, quota, onClose }: { c: Copy; merchantNo: string; quota: PayQuota; onClose: () => void }) {
  const qc = useQueryClient();
  const [limit, setLimit] = useState("");
  const setQuota = useMutation({
    mutationFn: () => api.setPayQuota({
      merchantNo,
      storeNo: quota.storeNo || undefined,
      // 界面按元收，接口按分 —— 两边单位不一致是这类字段最常见的一种错，
      // 且错了不报：填 5000 想要 50 元，实际设成 5000 元
      quotaLimitMinor: majorToMinor(limit),
    }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["pay-quotas", merchantNo] });
      notify.success(c.adToastQuotaSaved);
      onClose();
    },
  });
  return (
    <FormDialog open title={c.adQuotaSet} desc={`${merchantNo} · ${quota.storeNo || c.adEntityLevel}`} onClose={onClose}
      submitText={c.adQuotaSet} submitting={setQuota.isPending} disabled={!limit || Number.isNaN(Number(limit))} onSubmit={() => setQuota.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="ad-quota" required>{c.adQuotaFieldLimit}</Label>
        <Input id="ad-quota" value={limit} onChange={(e) => setLimit(e.target.value)} />
      </div>
    </FormDialog>
  );
}
