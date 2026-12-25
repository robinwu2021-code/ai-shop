"use client";

// 准入页的两个填写弹窗：记一笔保证金、设一个收款号的额度。
import { majorToMinor } from "@ai-shop/core/money";
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { yuanToMinor } from "@/lib/utils";
import type { DepositTxnType, PayQuota } from "@/lib/types";
import { FilterSelect } from "@/components/ui/filter-select";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import type { MerchantsCopy as Copy } from "./copy";

/** 文案表是扁平的 Record<string,string>，枚举到文案的映射在组件里拼。 */
export const depositTxnLabel = (c: Copy): Record<DepositTxnType, string> => ({
  PAY: c.adTxnPay, REFUND: c.adTxnRefund, FREEZE: c.adTxnFreeze,
  UNFREEZE: c.adTxnUnfreeze, DEDUCT: c.adTxnDeduct,
});

const TXN_TYPES: DepositTxnType[] = ["PAY", "REFUND", "FREEZE", "UNFREEZE", "DEDUCT"];

export function DepositTxnDialog({ c, merchantNo, requestNo, onClose, onDone }: {
  c: Copy; merchantNo: string;
  /** 幂等键由宿主持有：重试、关掉重开都要沿用同一个 */
  requestNo: string;
  onClose: () => void; onDone: () => void;
}) {
  const qc = useQueryClient();
  const label = depositTxnLabel(c);
  const [txnType, setTxnType] = useState<DepositTxnType>("PAY");
  const [amount, setAmount] = useState("");
  const [reason, setReason] = useState("");
  // 界面按元收，接口按分（与下面的额度弹窗同一口径）
  const minor = yuanToMinor(amount);
  const addTxn = useMutation({
    mutationFn: (amountMinor: number) =>
      api.addDepositTxn({
        merchantNo,
        txnType,
        /*
         * 方向由类型决定，**退还与扣划都是负的**。
         *
         * 上一版只对 DEDUCT 取负，于是「退还 2000」发出去是 +2000，
         * 后端 paid = paid + amountMinor 照单全收：实缴从 2000 涨到 4000，
         * 而流水上写着「退还」。两侧都不报错，只有对账时才会发现。
         * 后端现在也按类型校验符号，这里是第一道。
         */
        amountMinor: txnType === "DEDUCT" || txnType === "REFUND"
          ? -amountMinor
          : amountMinor,
        reason: reason || undefined,
        requestNo,
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["deposit", merchantNo] });
      qc.invalidateQueries({ queryKey: ["deposit-txns", merchantNo] });
      notify.success(c.adToastTxnAdded);
      onDone();
    },
  });
  return (
    <FormDialog open title={c.adAddTxn} desc={merchantNo} onClose={onClose} submitText={c.adTxnSubmit}
      danger={txnType === "DEDUCT"} submitting={addTxn.isPending} disabled={!minor} onSubmit={() => minor && addTxn.mutate(minor)}>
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
    </FormDialog>
  );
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
