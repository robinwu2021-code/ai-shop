"use client";

// 平台活动的两种编辑，各一个载体：
//   - 草稿：整套规则都能改，字段多，用抽屉；只存草稿，发布是列表上单独的一步。
//   - 已发布：商家已经照着规则报名、算过「最多承担」，后端只放开报名截止与预算，用弹窗只放这两项。
import { majorToMinor, minorToMajor } from "@ai-shop/core/money";
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { Button } from "@/components/ui/button";
import { Drawer } from "@/components/ui/drawer";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Switch } from "@/components/ui/switch";
import type { OpsPlatformActivity, OpsPlatformDraft } from "@/lib/types";
import type { MarketingCopy } from "./copy";

export interface Form {
  activityNo?: string;
  name: string;
  triggerType: "AMOUNT" | "QTY" | "NONE";
  threshold: string;
  cut: string;
  startDay: string;
  endDay: string;
  deadlineDay: string;
  shareBp: number;
  budget: string;
  minRating: string;
  noViolation: boolean;
  categories: string;
  cities: string;
}

export function day(ms: number | null | undefined, offsetDays = 0): string {
  const d = new Date((ms ?? Date.now()) + offsetDays * 86_400_000);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
}

const EMPTY: Form = {
  name: "", triggerType: "AMOUNT", threshold: "99", cut: "20",
  startDay: day(null, 7), endDay: day(null, 17), deadlineDay: day(null, 3), shareBp: 5000, budget: "50000",
  minRating: "4.5", noViolation: true, categories: "", cities: "",
};

export function toForm(a: OpsPlatformActivity): Form {
  return {
    activityNo: a.activityNo, name: a.name,
    triggerType: (a.triggerType as Form["triggerType"]) || "NONE",
    threshold: a.triggerType === "QTY" ? String(a.triggerQty ?? "") : minorToMajor(a.triggerAmountMinor ?? 0).toString(),
    cut: minorToMajor(a.benefitAmountMinor ?? 0).toString(),
    startDay: day(a.startAt), endDay: day(a.endAt), deadlineDay: day(a.enrollDeadline),
    shareBp: a.platformShareBp, budget: a.budgetMinor == null ? "" : minorToMajor(a.budgetMinor).toString(),
    minRating: a.enrollRule.minRating == null ? "" : String(a.enrollRule.minRating),
    noViolation: a.enrollRule.noViolation,
    categories: a.enrollRule.categoryNos.join(","), cities: a.enrollRule.cityCodes.join(","),
  };
}

const splitList = (s: string) => s.split(/[,，]/).map((x) => x.trim()).filter(Boolean);

export function toDraft(f: Form, publish: boolean): OpsPlatformDraft {
  return {
    activityNo: f.activityNo,
    name: f.name.trim(),
    triggerType: f.triggerType,
    triggerAmountMinor: f.triggerType === "AMOUNT" ? majorToMinor(f.threshold) : null,
    triggerQty: f.triggerType === "QTY" ? Number(f.threshold) : null,
    benefitAmountMinor: majorToMinor(f.cut),
    startAt: new Date(`${f.startDay}T00:00:00`).getTime(),
    endAt: new Date(`${f.endDay}T23:59:59`).getTime(),
    enrollDeadline: new Date(`${f.deadlineDay}T23:59:59`).getTime(),
    platformShareBp: f.shareBp,
    budgetMinor: f.budget ? majorToMinor(f.budget) : null,
    enrollRule: {
      minRating: f.minRating ? Number(f.minRating) : null,
      noViolation: f.noViolation,
      categoryNos: splitList(f.categories),
      cityCodes: splitList(f.cities),
    },
    publish,
  };
}

export const shareLabel = (c: MarketingCopy, bp: number) =>
  bp >= 10000 ? c.platformShareAll : bp >= 5000 ? c.platformShareHalf : c.platformShareNone;

/** 存草稿、发布、改已发布的，后端是同一个端点，差别只在 publish */
export function useSavePlatform(c: MarketingCopy, onDone?: () => void) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ f, publish }: { f: Form; publish: boolean }) => api.savePlatformActivity(toDraft(f, publish)),
    onSuccess: () => {
      notify.success(c.platformSaved);
      void qc.invalidateQueries({ queryKey: ["platform-activities"] });
      onDone?.();
    },
    onError: (e: Error) => notify.error(e.message),
  });
}

/** `activity` 为 null 即新建 */
export function PlatformDraftDrawer({ c, activity, onClose }: {
  c: MarketingCopy; activity: OpsPlatformActivity | null; onClose: () => void;
}) {
  const { t } = useI18n();
  const [f, setForm] = useState<Form>(() => (activity ? toForm(activity) : { ...EMPTY }));
  const set = (patch: Partial<Form>) => setForm((x) => ({ ...x, ...patch }));
  const save = useSavePlatform(c, onClose);

  return (
    <Drawer
      open
      onOpenChange={(o) => !o && onClose()}
      title={activity ? c.platformEdit : c.platformNew}
      desc={activity?.documentNo ?? undefined}
      footer={
        <>
          <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
          <Button loading={save.isPending} onClick={() => save.mutate({ f, publish: false })}>{c.platformSaveDraft}</Button>
        </>
      }
    >
      <div className="space-y-4">
        <div className="space-y-1">
          <Label htmlFor="pa-name" required>{c.platformName}</Label>
          <Input id="pa-name" className="w-full" value={f.name} maxLength={64}
            onChange={(e) => set({ name: e.target.value })} />
        </div>
        <div className="space-y-1">
          <Label htmlFor="pa-play">{c.platformPlay}</Label>
          <Select id="pa-play" className="w-full" value={f.triggerType}
            onChange={(e) => set({ triggerType: e.target.value as Form["triggerType"] })}>
            <option value="AMOUNT">{c.platformPlayAMOUNT}</option>
            <option value="QTY">{c.platformPlayQTY}</option>
            <option value="NONE">{c.platformPlayNONE}</option>
          </Select>
        </div>
        <div className="grid grid-cols-2 gap-3">
          {f.triggerType !== "NONE" && (
            <div className="space-y-1">
              <Label htmlFor="pa-th" required>{f.triggerType === "QTY" ? c.platformThresholdQty : c.platformThreshold}</Label>
              <Input id="pa-th" className="w-full" inputMode="decimal" value={f.threshold} maxLength={10}
                onChange={(e) => set({ threshold: e.target.value })} />
            </div>
          )}
          <div className="space-y-1">
            <Label htmlFor="pa-cut" required>{c.platformCut}</Label>
            <Input id="pa-cut" className="w-full" inputMode="decimal" value={f.cut} maxLength={10}
              onChange={(e) => set({ cut: e.target.value })} />
          </div>
        </div>
        {/* 两列：抽屉宽度下三列放不下「2026/09/26 + 日历图标」，年份会被截掉 */}
        <div className="grid grid-cols-2 gap-3">
          <div className="space-y-1">
            <Label htmlFor="pa-start" required>{c.platformStart}</Label>
            <Input id="pa-start" type="date" className="w-full" value={f.startDay}
              onChange={(e) => set({ startDay: e.target.value })} />
          </div>
          <div className="space-y-1">
            <Label htmlFor="pa-end" required>{c.platformEnd}</Label>
            <Input id="pa-end" type="date" className="w-full" value={f.endDay}
              onChange={(e) => set({ endDay: e.target.value })} />
          </div>
        </div>
        <div className="grid grid-cols-2 gap-3">
          <div className="space-y-1">
            <Label htmlFor="pa-dl" required>{c.platformDeadline}</Label>
            <Input id="pa-dl" type="date" className="w-full" value={f.deadlineDay}
              onChange={(e) => set({ deadlineDay: e.target.value })} />
          </div>
        </div>
        <div className="space-y-1">
          <Label>{c.platformShare}</Label>
          <div className="flex gap-2">
            {[10000, 5000, 0].map((bp) => (
              <Button key={bp} size="sm" variant={f.shareBp === bp ? "default" : "outline"}
                onClick={() => set({ shareBp: bp })}>{shareLabel(c, bp)}</Button>
            ))}
          </div>
        </div>
        <div className="space-y-1">
          <Label htmlFor="pa-budget" required={f.shareBp > 0}>{c.platformBudget}</Label>
          <Input id="pa-budget" className="w-full" inputMode="decimal" value={f.budget} maxLength={12}
            onChange={(e) => set({ budget: e.target.value })} />
        </div>
        <div className="space-y-2">
          <Label>{c.platformRule}</Label>
          <div className="grid grid-cols-2 gap-3">
            <div className="space-y-1">
              <Label htmlFor="pa-rating">{c.platformMinRating}</Label>
              <Input id="pa-rating" className="w-full" inputMode="decimal" value={f.minRating} maxLength={4}
                onChange={(e) => set({ minRating: e.target.value })} />
            </div>
            <label className="flex items-center gap-2 pt-6">
              <Switch checked={f.noViolation} onChange={(v) => set({ noViolation: v })} />
              <span>{c.platformNoViolation}</span>
            </label>
          </div>
          <div className="space-y-1">
            <Label htmlFor="pa-cat">{c.platformCategories}</Label>
            <Input id="pa-cat" className="w-full" value={f.categories} maxLength={200}
              onChange={(e) => set({ categories: e.target.value })} />
          </div>
          <div className="space-y-1">
            <Label htmlFor="pa-city">{c.platformCities}</Label>
            <Input id="pa-city" className="w-full" value={f.cities} maxLength={200}
              onChange={(e) => set({ cities: e.target.value })} />
          </div>
        </div>
      </div>
    </Drawer>
  );
}

export function PlatformAdjustDialog({ c, activity, onClose }: {
  c: MarketingCopy; activity: OpsPlatformActivity; onClose: () => void;
}) {
  const [f, setForm] = useState<Form>(() => toForm(activity));
  const save = useSavePlatform(c, onClose);
  return (
    <FormDialog open title={c.platformAdjust} desc={activity.name} onClose={onClose}
      submitText={c.save} submitting={save.isPending} onSubmit={() => save.mutate({ f, publish: true })}>
      <div className="space-y-1">
        <Label htmlFor="pa-dl" required>{c.platformDeadline}</Label>
        <Input id="pa-dl" type="date" className="w-full" value={f.deadlineDay}
          onChange={(e) => { const deadlineDay = e.target.value; setForm((x) => ({ ...x, deadlineDay })); }} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="pa-budget" required={f.shareBp > 0}>{c.platformBudget}</Label>
        <Input id="pa-budget" className="w-full" inputMode="decimal" value={f.budget} maxLength={12}
          onChange={(e) => { const budget = e.target.value; setForm((x) => ({ ...x, budget })); }} />
      </div>
    </FormDialog>
  );
}
