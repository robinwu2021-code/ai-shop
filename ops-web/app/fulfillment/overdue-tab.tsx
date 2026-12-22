"use client";

// 逾期规则（矩阵 P-5.1）：平台只有一份规则，页面本身就是表单，没有列表也没有弹窗。
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { MIN_OVERDUE_GRACE_HOURS } from "@/lib/constants";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { useEditableConfig } from "@/lib/use-editable-config";
import type { OverdueAction } from "@/lib/types";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { ConfigCard } from "@/components/ui/config-card";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import type { FulfillmentCopy } from "./copy";

const ACTION_OPTIONS: { value: OverdueAction; labelKey: keyof FulfillmentCopy }[] = [
  { value: "POSTPONE", labelKey: "actionPostpone" },
  { value: "VOID", labelKey: "actionVoid" },
];

export function OverdueTab({ c, canEdit }: { c: FulfillmentCopy; canEdit: boolean }) {
  const qc = useQueryClient();
  const rule = useQuery({ queryKey: ["overdue-rule"], queryFn: () => api.getOverdueRule() });

  const { form: editing, set: setField, reset: resetForm } = useEditableConfig(rule.data, (d) => ({
    action: d.action,
    graceHours: String(d.graceHours),
    maxPostpone: String(d.maxPostpone),
  }));

  const saveRule = useMutation({
    mutationFn: () =>
      api.saveOverdueRule({
        action: editing!.action,
        graceHours: Number(editing!.graceHours),
        maxPostpone: Number(editing!.maxPostpone),
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["overdue-rule"] });
      resetForm();
      notify.success(c.toastRuleSaved);
    },
  });

  return (
    <ConfigCard
      title={c.ruleTitle}
      readOnly={!canEdit && (
        <ReadOnlyNotice what={c.ruleReadOnlyWhat} perm="fulfillment:rule:update" note={c.ruleReadOnlyNote} className="mb-3" />
      )}
      onSave={() => saveRule.mutate()}
      saving={saveRule.isPending}
      canSave={canEdit}
      updatedAt={rule.data?.updatedAt}
      updatedBy={rule.data?.updatedBy}
    >
      {editing && (
        <>
          <div className="space-y-1">
            <Label htmlFor="of-action">{c.fieldAction}</Label>
            <Select
              id="of-action"
              className="w-full"
              disabled={!canEdit}
              value={editing.action}
              onChange={(e) => setField("action", e.target.value as OverdueAction)}
            >
              {ACTION_OPTIONS.map((o) => <option key={o.value} value={o.value}>{c[o.labelKey]}</option>)}
            </Select>
          </div>
          <div className="space-y-1">
            <Label htmlFor="of-grace" required>{c.fieldGrace}</Label>
            <Input
              id="of-grace"
              className="w-full"
              disabled={!canEdit}
              value={editing.graceHours}
              onChange={(e) => setField("graceHours", e.target.value)}
            />
            <p className="txt-caption text-muted-foreground">
              {fill(c.graceHint, { n: MIN_OVERDUE_GRACE_HOURS })}
            </p>
          </div>
          {editing.action === "POSTPONE" && (
            <div className="space-y-1">
              <Label htmlFor="of-max" required>{c.fieldMaxPostpone}</Label>
              <Input
                id="of-max"
                className="w-full"
                disabled={!canEdit}
                value={editing.maxPostpone}
                onChange={(e) => setField("maxPostpone", e.target.value)}
              />
              <p className="txt-caption text-muted-foreground">{c.maxPostponeHint}</p>
            </div>
          )}
        </>
      )}
    </ConfigCard>
  );
}
