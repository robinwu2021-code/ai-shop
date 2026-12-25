"use client";

// 建券 / 改券（TDD-营销预算前置）。字段随类型切换显隐——折扣券封顶必填，
// 满减券根本不问封顶，避免运营看着一个跟当前类型无关的必填框发懵。
//
// 预算留在这张表单里、不拆去「调整预算」：后端按「预算 ≥ 发行量 × 单张最大优惠」一起校验，
// 分两次提交的话，加发行量那一次会被旧预算挡住。
import { majorToMinor, minorToMajor } from "@ai-shop/core/money";
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import type { Coupon, CouponBuildableType } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Drawer, FieldGrid } from "@/components/ui/drawer";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import type { MarketingCopy } from "./copy";
import { toDatetimeLocal } from "@/lib/utils";

/** 字段都是字符串——数值转换与校验留到提交那一刻，与 MemberTab 的 Form 同一套做法。 */
interface Form {
  couponNo?: string;
  name: string;
  type: CouponBuildableType;
  faceMinor: string;
  discountRate: string;
  maxDiscountMinor: string;
  threshold: string;
  totalCount: string;
  perUserLimit: string;
  budget: string;
  validFrom: string;
  validTo: string;
}

const EMPTY: Form = {
  name: "", type: "FULL_CUT", faceMinor: "", discountRate: "", maxDiscountMinor: "",
  threshold: "", totalCount: "", perUserLimit: "1", budget: "", validFrom: "", validTo: "",
};

const toForm = (x: Coupon): Form => ({
  couponNo: x.couponNo, name: x.name, type: x.type === "DISCOUNT" ? "DISCOUNT" : "FULL_CUT",
  faceMinor: x.type === "DISCOUNT" ? "" : String(minorToMajor(x.value)),
  discountRate: x.type === "DISCOUNT" ? (x.value / 1000).toFixed(1) : "",
  maxDiscountMinor: x.type === "DISCOUNT" ? String(minorToMajor(x.maxDiscountMinor)) : "",
  threshold: x.threshold ? String(minorToMajor(x.threshold)) : "",
  totalCount: String(x.totalCount), perUserLimit: String(x.perUserLimit),
  budget: x.budget ? String(minorToMajor(x.budget)) : "",
  validFrom: toDatetimeLocal(x.validFrom), validTo: toDatetimeLocal(x.validTo),
});

/** `coupon` 为 null 即新建。关闭即卸载，换一张券打开不残留上一张的输入。 */
export function CouponFormDrawer({ c, coupon, onClose }: { c: MarketingCopy; coupon: Coupon | null; onClose: () => void }) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const [form, setForm] = useState<Form>(() => (coupon ? toForm(coupon) : EMPTY));
  const set = (patch: Partial<Form>) => setForm((p) => ({ ...p, ...patch }));
  const issued = coupon?.issued ?? 0;

  const save = useMutation({
    mutationFn: (f: Form) =>
      api.saveCoupon({
        couponNo: f.couponNo, name: f.name, type: f.type,
        faceMinor: f.type === "FULL_CUT" ? majorToMinor(f.faceMinor) : undefined,
        // 折扣输入的是"折"（8.5 = 八五折），万分比 = 折 × 1000
        discountRate: f.type === "DISCOUNT" ? Math.round(Number(f.discountRate) * 1000) : undefined,
        maxDiscountMinor: f.type === "DISCOUNT" ? majorToMinor(f.maxDiscountMinor) : undefined,
        threshold: f.threshold ? majorToMinor(f.threshold) : 0,
        totalCount: Math.round(Number(f.totalCount)),
        perUserLimit: f.perUserLimit ? Math.round(Number(f.perUserLimit)) : 1,
        budget: f.budget ? majorToMinor(f.budget) : 0,
        validFrom: new Date(f.validFrom).getTime(),
        validTo: new Date(f.validTo).getTime(),
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["coupons"] });
      notify.success(c.toastCouponSaved);
      onClose();
    },
  });

  return (
    <Drawer
      open
      onOpenChange={(o) => !o && onClose()}
      title={coupon ? fill(c.editCouponTitle, { name: form.name }) : c.newCouponTitle}
      desc={coupon?.documentNo ?? undefined}
      footer={
        <>
          <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
          <Button loading={save.isPending} onClick={() => save.mutate(form)}>{c.btnSaveCoupon}</Button>
        </>
      }
    >
      <div className="space-y-4">
        {issued > 0 && <Notice tone="warning">{fill(c.issuedLockedNotice, { n: issued })}</Notice>}
        <div className="space-y-1">
          <Label htmlFor="cp-name" required>{c.fieldCouponName}</Label>
          <Input id="cp-name" className="w-full" value={form.name}
            onChange={(e) => set({ name: e.target.value })} />
        </div>
        <div className="space-y-1">
          <Label htmlFor="cp-type" required>{c.fieldCouponType}</Label>
          <Select id="cp-type" className="w-full" value={form.type}
            onChange={(e) => set({ type: e.target.value as CouponBuildableType })}>
            <option value="FULL_CUT">{c.ctFullCut}</option>
            <option value="DISCOUNT">{c.ctDiscount}</option>
          </Select>
        </div>
        <FieldGrid>
          {form.type === "FULL_CUT" ? (
            <div className="space-y-1">
              <Label htmlFor="cp-face" required>{c.fieldFace}</Label>
              <Input id="cp-face" className="w-full" value={form.faceMinor}
                onChange={(e) => set({ faceMinor: e.target.value })} />
            </div>
          ) : (
            <>
              <div className="space-y-1">
                <Label htmlFor="cp-rate" required>{c.fieldDiscountRate}</Label>
                <Input id="cp-rate" className="w-full" value={form.discountRate}
                  onChange={(e) => set({ discountRate: e.target.value })} />
                <p className="txt-caption text-muted-foreground">{c.discountRateHint}</p>
              </div>
              <div className="space-y-1">
                <Label htmlFor="cp-cap" required>{c.fieldMaxDiscount}</Label>
                <Input id="cp-cap" className="w-full" value={form.maxDiscountMinor}
                  onChange={(e) => set({ maxDiscountMinor: e.target.value })} />
                <p className="txt-caption text-muted-foreground">{c.maxDiscountHint}</p>
              </div>
            </>
          )}
          <div className="space-y-1">
            <Label htmlFor="cp-threshold">{c.fieldThreshold}</Label>
            <Input id="cp-threshold" className="w-full" value={form.threshold}
              onChange={(e) => set({ threshold: e.target.value })} />
            <p className="txt-caption text-muted-foreground">{c.thresholdHint}</p>
          </div>
        </FieldGrid>
        <FieldGrid>
          <div className="space-y-1">
            <Label htmlFor="cp-total" required>{c.fieldTotalCount}</Label>
            <Input id="cp-total" className="w-full" value={form.totalCount}
              onChange={(e) => set({ totalCount: e.target.value })} />
          </div>
          <div className="space-y-1">
            <Label htmlFor="cp-per-user">{c.fieldPerUserLimit}</Label>
            <Input id="cp-per-user" className="w-full" value={form.perUserLimit}
              onChange={(e) => set({ perUserLimit: e.target.value })} />
          </div>
        </FieldGrid>
        <div className="space-y-1">
          <Label htmlFor="cp-budget">{c.fieldCouponBudget}</Label>
          <Input id="cp-budget" className="w-full" value={form.budget}
            onChange={(e) => set({ budget: e.target.value })} />
          <p className="txt-caption text-muted-foreground">{c.couponBudgetHint}</p>
        </div>
        <FieldGrid>
          <div className="space-y-1">
            <Label htmlFor="cp-from" required>{c.fieldValidFrom}</Label>
            <Input id="cp-from" type="datetime-local" className="w-full" value={form.validFrom}
              onChange={(e) => set({ validFrom: e.target.value })} />
          </div>
          <div className="space-y-1">
            <Label htmlFor="cp-to" required>{c.fieldValidTo}</Label>
            <Input id="cp-to" type="datetime-local" className="w-full" value={form.validTo}
              onChange={(e) => set({ validTo: e.target.value })} />
          </div>
        </FieldGrid>
      </div>
    </Drawer>
  );
}
