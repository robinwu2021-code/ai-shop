"use client";

// 会员卡的新建 / 编辑抽屉。启停在列表的「更多」里，这里只有保存。
import { majorToMinor } from "@ai-shop/core/money";
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { MINOR_UNIT } from "@/lib/constants";
import type { Benefit, BenefitKind, MemberCard } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Drawer, DrawerSection, FieldGrid } from "@/components/ui/drawer";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import type { MarketingCopy } from "./copy";

interface Form {
  cardNo?: string;
  name: string;
  level: string;
  priceMonthly: string;
  benefits: Benefit[];
}

const toForm = (m: MemberCard): Form => ({
  cardNo: m.cardNo, name: m.name, level: String(m.level),
  priceMonthly: String(m.priceMonthly / MINOR_UNIT),
  benefits: m.benefits.map((b) => ({ ...b })),
});

const EMPTY: Form = { name: "", level: "1", priceMonthly: "9", benefits: [] };

export const benefitLabels = (c: MarketingCopy): Record<BenefitKind, string> => ({
  DISCOUNT: c.bkDiscount, FREE_SHIPPING: c.bkFreeShipping,
  COUPON_PACK: c.bkCouponPack, POINTS_BOOST: c.bkPointsBoost,
});

/** `card` 为 null 即新建 */
export function MemberCardDrawer({ c, card, onClose }: { c: MarketingCopy; card: MemberCard | null; onClose: () => void }) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const benefitLabel = benefitLabels(c);
  const [editing, setEditing] = useState<Form>(() => (card ? toForm(card) : EMPTY));
  // 持卡人数决定权益能不能改
  const holders = card?.holderCount ?? 0;
  const locked = holders > 0;

  // 赠券权益要绑一张已启用的券：下拉里只给 ACTIVE 的，选不出草稿券
  const activeCoupons = useQuery({
    queryKey: ["coupons", "active"],
    queryFn: () => api.listCoupons({ status: "ACTIVE", size: 100 }),
  });

  const save = useMutation({
    mutationFn: () =>
      api.saveMemberCard({
        cardNo: editing.cardNo,
        name: editing.name,
        level: Number(editing.level),
        priceMonthly: majorToMinor(editing.priceMonthly),
        benefits: editing.benefits,
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["member-cards"] });
      notify.success(c.toastCardSaved);
      onClose();
    },
  });

  const setBenefit = (i: number, patch: Partial<Benefit>) =>
    setEditing((p) => ({ ...p, benefits: p.benefits.map((b, j) => (j === i ? { ...b, ...patch } : b)) }));

  return (
    <Drawer
      open
      onOpenChange={(o) => !o && onClose()}
      title={card ? fill(c.editCardTitle, { name: editing.name }) : c.newCardTitle}
      desc={card?.cardNo}
      width="w-[560px]"
      footer={
        <>
          <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
          <Button loading={save.isPending} onClick={() => save.mutate()}>{c.btnSaveCard}</Button>
        </>
      }
    >
      {locked && (
        <Notice className="mb-4" tone="warning">
          {fill(c.lockedNotice, { n: holders })}
        </Notice>
      )}

      <DrawerSection first title={c.secCardBasic}>
        <div className="mb-3 space-y-1">
          <Label htmlFor="mc-name" required>{c.colCardName}</Label>
          <Input id="mc-name" className="w-full" value={editing.name}
            onChange={(e) => setEditing((p) => ({ ...p, name: e.target.value }))} />
        </div>
        <FieldGrid>
          <div className="mb-3 space-y-1">
            <Label htmlFor="mc-level" required>{c.colLevel}</Label>
            <Input id="mc-level" className="w-full" value={editing.level}
              onChange={(e) => setEditing((p) => ({ ...p, level: e.target.value }))} />
          </div>
          <div className="mb-3 space-y-1">
            <Label htmlFor="mc-price" required>{c.fieldPrice}</Label>
            {/* 有人持卡就锁死：用户买的是当初那个价 */}
            <Input id="mc-price" className="w-full" value={editing.priceMonthly} disabled={locked}
              onChange={(e) => setEditing((p) => ({ ...p, priceMonthly: e.target.value }))} />
          </div>
        </FieldGrid>
      </DrawerSection>

      <DrawerSection title={c.secBenefits}>
        <div className="space-y-2">
          {editing.benefits.map((b, i) => (
            <div key={i} className="flex items-center gap-2">
              <Select className="w-36" value={b.kind} disabled={locked} aria-label={c.fieldBenefitKind}
                onChange={(e) => setBenefit(i, { kind: e.target.value as BenefitKind, couponNo: null })}>
                {(Object.keys(benefitLabel) as BenefitKind[]).map((k) => (
                  <option key={k} value={k}>{benefitLabel[k]}</option>
                ))}
              </Select>
              <Input className="w-24" value={String(b.value)} disabled={locked} aria-label={c.fieldBenefitValue}
                onChange={(e) => setBenefit(i, { value: Number(e.target.value) })} />
              {b.kind === "COUPON_PACK" && (
                <Select className="flex-1" value={b.couponNo ?? ""} disabled={locked} aria-label={c.fieldCoupon}
                  onChange={(e) => setBenefit(i, { couponNo: e.target.value })}>
                  <option value="">{c.pickCoupon}</option>
                  {activeCoupons.data?.records.map((cp) => (
                    <option key={cp.couponNo} value={cp.couponNo}>{cp.name}</option>
                  ))}
                </Select>
              )}
              <Button size="sm" variant="ghost" disabled={locked}
                onClick={() => setEditing((p) => ({ ...p, benefits: p.benefits.filter((_, j) => j !== i) }))}>
                {c.actionRemoveBenefit}
              </Button>
            </div>
          ))}
        </div>
        <Button className="mt-2" size="sm" variant="outline" disabled={locked}
          onClick={() => setEditing((p) => ({ ...p, benefits: [...p.benefits, { kind: "FREE_SHIPPING", value: 1 }] }))}>
          {c.btnAddBenefit}
        </Button>
        <p className="mt-3 txt-caption text-muted-foreground">{c.benefitsHint}</p>
      </DrawerSection>
    </Drawer>
  );
}
