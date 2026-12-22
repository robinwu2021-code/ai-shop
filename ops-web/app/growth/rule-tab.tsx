"use client";

// 归因规则：纯配置页，一份规则一个保存。优先级、窗口、冲突处置、新客因子一起生效，不拆开提交。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import {
  ATTR_SOURCES, ATTR_WINDOW_MAX, ATTR_WINDOW_MIN,
  type AttrSource, type ConflictPolicy, type NewUserFactor,
} from "@/lib/types";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { Button } from "@/components/ui/button";
import { CheckboxField } from "@/components/ui/checkbox";
import { ConfigCard } from "@/components/ui/config-card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Radio, RadioGroup } from "@/components/ui/radio-group";
import type { GrowthCopy } from "./copy";

const SOURCE_LABEL = (c: GrowthCopy): Record<AttrSource, string> => ({
  STORE_CODE: c.srcStoreCode,
  INVITER: c.srcInviter,
  CHANNEL: c.srcChannel,
});

/** B1 的三个候选。文案要把代价写出来 —— 否则看起来只是三个名词。 */
const POLICIES = (c: GrowthCopy): { value: ConflictPolicy; label: string; hint: string }[] => [
  { value: "KEEP_FIRST", label: c.conflictKeepFirst, hint: c.conflictKeepFirstHint },
  { value: "OVERWRITE", label: c.conflictOverwrite, hint: c.conflictOverwriteHint },
  { value: "ASK_USER", label: c.conflictAskUser, hint: c.conflictAskUserHint },
];

const FACTORS = (c: GrowthCopy): { value: NewUserFactor; label: string; hint: string }[] => [
  { value: "DEVICE", label: c.factorDevice, hint: c.factorDeviceHint },
  { value: "PHONE", label: c.factorPhone, hint: c.factorPhoneHint },
];

export function RuleTab({ c, canEdit }: { c: GrowthCopy; canEdit: boolean }) {
  const qc = useQueryClient();
  const sourceLabel = SOURCE_LABEL(c);
  const policies = POLICIES(c);
  const factors = FACTORS(c);
  const rule = useQuery({ queryKey: ["attr-rule"], queryFn: () => api.getAttributionRule() });

  const [form, setForm] = useState<{
    priority: AttrSource[]; windowDays: string; conflictPolicy: ConflictPolicy; newUserFactors: NewUserFactor[];
  } | null>(null);
  const editing = form ?? (rule.data
    ? {
        priority: [...rule.data.priority],
        windowDays: String(rule.data.windowDays),
        conflictPolicy: rule.data.conflictPolicy,
        newUserFactors: [...rule.data.newUserFactors],
      }
    : null);

  const saveRule = useMutation({
    mutationFn: () =>
      api.saveAttributionRule({
        priority: editing!.priority,
        windowDays: Number(editing!.windowDays),
        conflictPolicy: editing!.conflictPolicy,
        newUserFactors: editing!.newUserFactors,
      }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["attr-rule"] }); setForm(null); notify.success(c.toastRuleSaved); },
  });

  /**
   * 表单编辑一律走**函数式更新**，不要 `setForm({ ...editing, ... })`。
   *
   * 实机踩到的 bug：连续点两个复选框时，第二次点击读到的 `editing` 还是上一次渲染的值
   * （`form` 尚未提交），于是第一次的变更被覆盖 —— 表现为"取消了两个因子，只有一个真的取消了"。
   * 输入框场景不容易触发（每次按键都重渲染），复选框连点是必然触发。
   */
  const patch = (fn: (prev: NonNullable<typeof editing>) => NonNullable<typeof editing>) =>
    setForm((prev) => fn(prev ?? editing!));

  /** 优先级上移：数组换位。做成拖拽会更好看，但列表只有三项，按钮更准也更好点。 */
  const moveUp = (i: number) => {
    if (i === 0) return;
    patch((p) => {
      const next = [...p.priority];
      [next[i - 1], next[i]] = [next[i], next[i - 1]];
      return { ...p, priority: next };
    });
  };

  return (
    <ConfigCard
      title={c.ruleTitle}
      readOnly={!canEdit && <ReadOnlyNotice what={c.ruleReadOnlyWhat} perm="growth:attribution:update" className="mb-3" />}
      notice={
        c.ruleNotice
      }
      onSave={() => saveRule.mutate()}
      saving={saveRule.isPending}
      canSave={canEdit}
      updatedAt={rule.data?.updatedAt}
      updatedBy={rule.data?.updatedBy}
    >
      {editing && (
        <>
            <div>
              <div className="mb-2 txt-strong">{c.priorityTitle}</div>
              <div className="space-y-1">
                {editing.priority.map((s, i) => (
                  <div key={s} className="flex items-center gap-2 rounded-field bg-secondary px-3 py-2">
                    <span className="tabular-nums text-muted-foreground">{i + 1}</span>
                    <span className="flex-1">{sourceLabel[s]}</span>
                    <Button size="sm" variant="ghost" disabled={!canEdit || i === 0} onClick={() => moveUp(i)}>{c.moveUp}</Button>
                  </div>
                ))}
              </div>
              <p className="mt-1 txt-caption text-muted-foreground">
                {fill(c.priorityHint, { n: ATTR_SOURCES.length })}
              </p>
            </div>

            <div className="space-y-1">
              <Label htmlFor="win" required>{c.fieldWindow}</Label>
              <Input id="win" className="w-full" disabled={!canEdit} value={editing.windowDays}
                onChange={(e) => patch((p) => ({ ...p, windowDays: e.target.value }))} />
              <p className="txt-caption text-muted-foreground">
                {fill(c.windowHint, { min: ATTR_WINDOW_MIN, max: ATTR_WINDOW_MAX })}
              </p>
            </div>

            <div>
              <div className="mb-2 txt-strong">{c.conflictTitle}</div>
              <RadioGroup value={editing.conflictPolicy} onChange={(v) => patch((p) => ({ ...p, conflictPolicy: v as ConflictPolicy }))}>
                {/* Radio 自带 desc 槽：代价说明与选项绑在一起，不会被读成两件事 */}
                {policies.map((p) => (
                  <Radio key={p.value} value={p.value} disabled={!canEdit} label={p.label} desc={p.hint} />
                ))}
              </RadioGroup>
            </div>

            <div>
              <div className="mb-2 txt-strong">{c.factorTitle}</div>
              {factors.map((f) => (
                <CheckboxField
                  key={f.value}
                  className="mb-2 items-start"
                  checked={editing.newUserFactors.includes(f.value)}
                  disabled={!canEdit}
                  label={
                    <span>
                      {f.label}
                      <span className="mt-0.5 block txt-caption text-muted-foreground">{f.hint}</span>
                    </span>
                  }
                  onChange={(v) =>
                    patch((p) => ({
                      ...p,
                      newUserFactors: v === true
                        ? [...p.newUserFactors, f.value]
                        : p.newUserFactors.filter((x) => x !== f.value),
                    }))
                  }
                />
              ))}
              <p className="txt-caption text-muted-foreground">
                {c.factorHint}
              </p>
            </div>
        </>
      )}
    </ConfigCard>
  );
}
