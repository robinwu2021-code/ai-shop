"use client";

// 外观文案：C 端默认皮肤与三条规则文案，两份配置各自保存。
//
// 配的东西**直接作用在 C 端**，所以每一项都写清了「改了之后用户会看到什么」，
// 而不是只给一个输入框。
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { C_END_THEMES, type ThemeKey } from "@/lib/stores/theme";
import { fill } from "@/lib/use-copy";
import { useEditableConfig } from "@/lib/use-editable-config";
import { fmtTime } from "@/lib/utils";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { ConfigCard } from "@/components/ui/config-card";
import { Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import type { SystemCopy } from "./copy";

export function AppearanceTab({ c, canTheme }: { c: SystemCopy; canTheme: boolean }) {
  return (
    <div className="grid gap-4 lg:grid-cols-2">
      <SkinCard c={c} canTheme={canTheme} />
      <RuleTextsCard c={c} canTheme={canTheme} />
    </div>
  );
}

function SkinCard({ c, canTheme }: { c: SystemCopy; canTheme: boolean }) {
  const { t } = useI18n();
  const qc = useQueryClient();
  const appearance = useQuery({ queryKey: ["appearance"], queryFn: () => api.getAppearance() });
  const { form, set, reset } = useEditableConfig(appearance.data, (d) => ({
    defaultSkin: d.defaultSkin,
    festivalSkin: d.festivalSkin ?? "",
  }));
  const save = useMutation({
    mutationFn: () =>
      api.saveAppearance({
        defaultSkin: form!.defaultSkin,
        festivalSkin: (form!.festivalSkin || undefined) as ThemeKey | undefined,
        festivalFrom: appearance.data?.festivalFrom,
        festivalTo: appearance.data?.festivalTo,
        fallbackLang: appearance.data?.fallbackLang ?? "zh",
      }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["appearance"] }); reset(); notify.success(c.toastSkinSaved); },
  });
  return (
    <ConfigCard
      className="max-w-none"
      title={c.cardSkin}
      readOnly={!canTheme && <ReadOnlyNotice what={c.skinReadOnlyWhat} perm="system:theme:update" className="mb-3" />}
      notice={c.skinNotice}
      onSave={() => save.mutate()}
      saveLabel={c.skinSaveLabel}
      saving={save.isPending}
      canSave={canTheme}
    >
      {form && (
        <>
          <div className="space-y-1">
            <Label htmlFor="sk-default" required>{c.fieldDefaultSkin}</Label>
            <Select id="sk-default" className="w-full" disabled={!canTheme} value={form.defaultSkin}
              onChange={(e) => set("defaultSkin", e.target.value as ThemeKey)}>
              {C_END_THEMES.map((s) => <option key={s.key} value={s.key}>{t(`theme.${s.key}`)}</option>)}
            </Select>
            <p className="txt-caption text-muted-foreground">{c.defaultSkinHint}</p>
          </div>
          <div className="space-y-1">
            <Label htmlFor="sk-fest">{c.fieldFestivalSkin}</Label>
            <Select id="sk-fest" className="w-full" disabled={!canTheme} value={form.festivalSkin}
              onChange={(e) => set("festivalSkin", e.target.value)}>
              <option value="">{c.festivalOff}</option>
              {C_END_THEMES.map((s) => <option key={s.key} value={s.key}>{t(`theme.${s.key}`)}</option>)}
            </Select>
            <p className="txt-caption text-muted-foreground">
              {fill(c.festivalRange, { from: fmtTime(appearance.data?.festivalFrom), to: fmtTime(appearance.data?.festivalTo) })}
            </p>
          </div>
        </>
      )}
    </ConfigCard>
  );
}

function RuleTextsCard({ c, canTheme }: { c: SystemCopy; canTheme: boolean }) {
  const qc = useQueryClient();
  const texts = useQuery({ queryKey: ["rule-texts"], queryFn: () => api.getRuleTexts() });
  const { form, set, reset } = useEditableConfig(texts.data, (d) => ({
    refund: d.refund, pickup: d.pickup, weighDiff: d.weighDiff,
  }));
  const save = useMutation({
    mutationFn: () => api.saveRuleTexts(form!),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["rule-texts"] }); reset(); notify.success(c.toastTextsSaved); },
  });
  return (
    <ConfigCard
      className="max-w-none"
      title={c.cardTexts}
      notice={c.textsNotice}
      readOnly={!canTheme && <ReadOnlyNotice what={c.textsReadOnlyWhat} perm="system:theme:update" className="mb-3" />}
      onSave={() => save.mutate()}
      saving={save.isPending}
      // 后端 POST /ops/rule-texts 判 system:theme:update（与皮肤同码），不是 param:update
      canSave={canTheme}
      updatedAt={texts.data?.updatedAt}
      updatedBy={texts.data?.updatedBy}
    >
      {form && ([
        ["refund", c.textRefund],
        ["pickup", c.textPickup],
        ["weighDiff", c.textWeighDiff],
      ] as const).map(([k, label]) => (
        <div key={k} className="space-y-1">
          <Label htmlFor={`rt-${k}`} required>{label}</Label>
          <Textarea id={`rt-${k}`} value={form[k]} disabled={!canTheme} onChange={(v) => set(k, v)} />
        </div>
      ))}
    </ConfigCard>
  );
}
