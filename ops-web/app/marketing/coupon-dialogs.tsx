"use client";

// 对一张券做的两件事，各一个弹窗：发券、调整预算。
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { money } from "@/lib/utils";
import type { Coupon, IssueTarget } from "@/lib/types";
import { Field } from "@/components/ui/drawer";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import type { MarketingCopy } from "./copy";
import { couponValue } from "./coupon-format";

interface Props { c: MarketingCopy; coupon: Coupon; onClose: () => void }

/** 后端目前只接「指定用户」，其余三种返回 10501；列出来但不可选，避免点了才知道不通 */
const SUPPORTED_TARGET: IssueTarget = "SINGLE_USER";

const TARGET_OPTIONS = (c: MarketingCopy): { value: IssueTarget; label: string }[] => [
  { value: "ALL", label: c.targetAll },
  { value: "NEW_USER", label: c.targetNewUser },
  { value: "COMMUNITY", label: c.targetCommunity },
  { value: "SINGLE_USER", label: c.targetSingleUser },
];

/** 发券：一次发放 = 一条留痕记录 + 一次预算占用 */
export function IssueCouponDialog({ c, coupon, onClose }: Props) {
  const qc = useQueryClient();
  const targetOptions = TARGET_OPTIONS(c);
  const [form, setForm] = useState<{ target: IssueTarget; targetDesc: string; userNo: string; count: string }>({
    target: SUPPORTED_TARGET, targetDesc: "", userNo: "", count: "1",
  });
  const issue = useMutation({
    mutationFn: () =>
      api.issueCoupon({
        couponNo: coupon.couponNo,
        target: form.target,
        targetDesc: form.targetDesc || targetOptions.find((o) => o.value === form.target)!.label,
        userNo: form.userNo.trim() || undefined,
        count: Number(form.count),
      }),
    onSuccess: (r) => {
      qc.invalidateQueries({ queryKey: ["coupons"] });
      qc.invalidateQueries({ queryKey: ["coupon-issues"] });
      notify.success(fill(c.toastIssued, { n: r.count, amount: money(r.amount) }));
      onClose();
    },
  });

  return (
    <FormDialog
      open title={fill(c.issueTitle, { name: coupon.name })} desc={coupon.documentNo ?? undefined} onClose={onClose}
      submitText={c.btnConfirmIssue} submitting={issue.isPending}
      disabled={form.target === "SINGLE_USER" && !form.userNo.trim()}
      onSubmit={() => issue.mutate()}
    >
      <Field className="mb-0" label={c.fieldRemainBudget}>
        <span className="tabular-nums">{money(Math.max(0, coupon.budget - coupon.issuedAmount))}</span>
        <span className="ms-2 text-muted-foreground">{fill(c.perCoupon, { value: couponValue(coupon, c) })}</span>
      </Field>
      <div className="space-y-1">
        <Label htmlFor="iss-target">{c.fieldTarget}</Label>
        <Select
          id="iss-target" className="w-full" value={form.target}
          onChange={(e) => { const target = e.target.value as IssueTarget; setForm((p) => ({ ...p, target })); }}
        >
          {targetOptions.map((o) => (
            <option key={o.value} value={o.value} disabled={o.value !== SUPPORTED_TARGET}>
              {o.value === SUPPORTED_TARGET ? o.label : fill(c.targetUnsupported, { target: o.label })}
            </option>
          ))}
        </Select>
      </div>
      {/*
        收券人。只在 SINGLE_USER 时出现，因为只有这一种后端能真发 ——
        其余三种的收件人在入口处就不存在（「定向说明」是自由文本，
        给不出社区号也给不出 userNo），后端会返回 10501「还没做完」。
      */}
      {form.target === "SINGLE_USER" && (
        <div className="space-y-1">
          <Label htmlFor="iss-user" required>{c.fieldUserNo}</Label>
          <Input id="iss-user" className="w-full" value={form.userNo} placeholder={c.userNoPlaceholder}
            onChange={(e) => { const userNo = e.target.value; setForm((p) => ({ ...p, userNo })); }} />
          <p className="txt-caption text-muted-foreground">{c.userNoHint}</p>
        </div>
      )}
      <div className="space-y-1">
        <Label htmlFor="iss-desc">{c.fieldTargetDesc}</Label>
        <Input id="iss-desc" className="w-full" value={form.targetDesc} placeholder={c.targetDescPlaceholder}
          onChange={(e) => { const targetDesc = e.target.value; setForm((p) => ({ ...p, targetDesc })); }} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="iss-count" required>{c.fieldCount}</Label>
        <Input id="iss-count" className="w-full" value={form.count}
          onChange={(e) => { const count = e.target.value; setForm((p) => ({ ...p, count })); }} />
        <p className="txt-caption text-muted-foreground">{c.countHint}</p>
      </div>
    </FormDialog>
  );
}

export function CouponBudgetDialog({ c, coupon, onClose }: Props) {
  const qc = useQueryClient();
  const [value, setValue] = useState((coupon.budget / 100).toFixed(2));
  const save = useMutation({
    mutationFn: () => api.setCouponBudget(coupon.couponNo, Math.round(Number(value) * 100)),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["coupons"] });
      notify.success(c.toastBudgetSaved);
      onClose();
    },
  });
  return (
    <FormDialog open title={c.budgetTitle} desc={coupon.documentNo ?? undefined} onClose={onClose}
      submitText={c.save} submitting={save.isPending} onSubmit={() => save.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="bud" required>{c.fieldBudget}</Label>
        <Input id="bud" className="w-full" value={value} onChange={(e) => setValue(e.target.value)} />
        <p className="txt-caption text-muted-foreground">{c.budgetHint}</p>
      </div>
    </FormDialog>
  );
}
