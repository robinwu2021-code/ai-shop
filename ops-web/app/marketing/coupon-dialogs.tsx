"use client";

// 对一张券做的两件事，各一个弹窗：发券、调整预算。
import { majorToMinor, toMajorText } from "@ai-shop/core/money";
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { money } from "@/lib/utils";
import type { Coupon } from "@/lib/types";
import { Field } from "@/components/ui/drawer";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import type { MarketingCopy } from "./copy";
import { couponValue } from "./coupon-format";

interface Props { c: MarketingCopy; coupon: Coupon; onClose: () => void }

/** 发券：一次发放 = 一条留痕记录 + 一次预算占用 */
export function IssueCouponDialog({ c, coupon, onClose }: Props) {
  const qc = useQueryClient();
  const [form, setForm] = useState({ targetDesc: "", userNo: "", count: "1" });
  const issue = useMutation({
    mutationFn: () =>
      api.issueCoupon({
        couponNo: coupon.couponNo,
        target: "SINGLE_USER",
        targetDesc: form.targetDesc || c.targetSingleUser,
        userNo: form.userNo.trim(),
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
      disabled={!form.userNo.trim()}
      onSubmit={() => issue.mutate()}
    >
      <Field className="mb-0" label={c.fieldRemainBudget}>
        <span className="tabular-nums">{money(Math.max(0, coupon.budget - coupon.issuedAmount))}</span>
        <span className="ms-2 text-muted-foreground">{fill(c.perCoupon, { value: couponValue(coupon, c) })}</span>
      </Field>
      <div className="space-y-1">
        <Label htmlFor="iss-user" required>{c.fieldUserNo}</Label>
        <Input id="iss-user" className="w-full" value={form.userNo} placeholder={c.userNoPlaceholder}
          onChange={(e) => { const userNo = e.target.value; setForm((p) => ({ ...p, userNo })); }} />
        <p className="txt-caption text-muted-foreground">{c.userNoHint}</p>
      </div>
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
  const [value, setValue] = useState(toMajorText(coupon.budget));
  const save = useMutation({
    mutationFn: () => api.setCouponBudget(coupon.couponNo, majorToMinor(value)),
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
