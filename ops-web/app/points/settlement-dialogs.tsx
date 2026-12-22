"use client";

// 门店积分结算的两个填表动作：生成账单、准备补收。只填原因的动作（确认/争议/重算/付款/回查）走确认框。
import { useState } from "react";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { usePointsText } from "@/lib/points-i18n";
import type { PointsReceivable } from "@/lib/types";

interface Base { target: string; pending: boolean; blocked: boolean; error?: string; onClose: () => void }

export function DraftStatementsDialog({ target, pending, blocked, error, onClose, onSubmit }: Base & {
  onSubmit: (value: { fromMillis: number; toMillis: number; reason: string }) => void;
}) {
  const { t } = usePointsText();
  const [f, setF] = useState({ from: "", to: "", reason: "" });
  const [invalid, setInvalid] = useState("");
  const submit = () => {
    const fromMillis = Date.parse(f.from), toMillis = Date.parse(f.to);
    if (!Number.isFinite(fromMillis) || !Number.isFinite(toMillis) || toMillis <= fromMillis) {
      setInvalid(t("结束时间必须晚于开始时间", "End must be after start")); return;
    }
    setInvalid("");
    onSubmit({ fromMillis, toMillis, reason: f.reason.trim() });
  };
  return (
    <FormDialog open onClose={onClose} title={t("生成账单", "Draft statements")} desc={target}
      submitText={t("生成所有原路由组", "Draft all original-route groups")} submitting={pending} disabled={blocked || !f.reason.trim()} onSubmit={submit}>
      <p className="txt-caption text-muted-foreground">{t("时间采用当前浏览器时区：", "Dates use the browser time zone: ")}{Intl.DateTimeFormat().resolvedOptions().timeZone}</p>
      <div className="space-y-1">
        <Label htmlFor="st-from" required>{t("开始（含）", "From (inclusive)")}</Label>
        <Input id="st-from" type="datetime-local" value={f.from} onChange={(e) => setF((x) => ({ ...x, from: e.target.value }))} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="st-to" required>{t("结束（不含）", "To (exclusive)")}</Label>
        <Input id="st-to" type="datetime-local" value={f.to} onChange={(e) => setF((x) => ({ ...x, to: e.target.value }))} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="st-reason" required>{t("操作原因", "Reason")}</Label>
        <Input id="st-reason" maxLength={500} value={f.reason} onChange={(e) => setF((x) => ({ ...x, reason: e.target.value }))} />
      </div>
      {(invalid || error) && <Notice tone="warning">{invalid || error}</Notice>}
    </FormDialog>
  );
}

export function CollectReceivableDialog({ target, debt, pending, blocked, error, onClose, onSubmit }: Base & {
  debt: PointsReceivable; onSubmit: (value: { amountMinor: number; reason: string }) => void;
}) {
  const { t } = usePointsText();
  const [f, setF] = useState({ amount: "", reason: "" });
  const [invalid, setInvalid] = useState("");
  const max = debt.outstandingMinor - debt.lockedMinor;
  const submit = () => {
    const amountMinor = Number(f.amount);
    if (!Number.isSafeInteger(amountMinor) || amountMinor <= 0 || amountMinor > max) {
      setInvalid(t("请填写可补收范围内的正整数金额", "Enter a positive integer within the outstanding amount")); return;
    }
    setInvalid("");
    onSubmit({ amountMinor, reason: f.reason.trim() });
  };
  return (
    <FormDialog open onClose={onClose} title={t("准备原账户补收指令", "Prepare collection to original account")} desc={`${debt.receivableNo} · ${target}`}
      submitText={t("准备补收", "Prepare collection")} submitting={pending} disabled={blocked || !f.reason.trim()} onSubmit={submit}>
      <div className="space-y-1">
        <Label htmlFor="rc-amount" required>{t("金额（最小货币单位）", "Amount (minor currency units)")}</Label>
        <Input id="rc-amount" type="number" step={1} min={1} max={max} value={f.amount} onChange={(e) => setF((x) => ({ ...x, amount: e.target.value }))} />
        <p className="txt-caption text-muted-foreground">{t("最多可补收", "Maximum")} {max}</p>
      </div>
      <div className="space-y-1">
        <Label htmlFor="rc-reason" required>{t("操作原因", "Reason")}</Label>
        <Input id="rc-reason" maxLength={500} value={f.reason} onChange={(e) => setF((x) => ({ ...x, reason: e.target.value }))} />
      </div>
      {(invalid || error) && <Notice tone="warning">{invalid || error}</Notice>}
    </FormDialog>
  );
}
