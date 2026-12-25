"use client";

// 售后规则：极速退 + 各环节时限，同一份配置一次保存。
import { majorToMinor, minorToMajor } from "@ai-shop/core/money";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { MIN_FAST_REFUND_HOURS } from "@/lib/constants";
import { useEditableConfig } from "@/lib/use-editable-config";
import { notify } from "@/lib/notify";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { ConfigCard } from "@/components/ui/config-card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Switch } from "@/components/ui/switch";
import type { AfterSalesCopy } from "./copy";

export function RuleTab({ c, canApprove }: { c: AfterSalesCopy; canApprove: boolean }) {
  const qc = useQueryClient();
  const rule = useQuery({ queryKey: ["fast-refund"], queryFn: () => api.getFastRefundRule() });

  // 表单状态走 useEditableConfig：patch 内部是函数式更新，
  // 连点开关不会丢更新（growth 页踩过那个 bug，这里是同一个模式）
  const { form: editing, set: setField, reset: resetRule } = useEditableConfig(rule.data, (d) => ({
    enabled: d.enabled,
    maxAmount: String(minorToMajor(d.maxAmount)),
    withinHours: String(d.withinHours),
    replyHours: String(d.replyHours),
    shipBackDays: String(d.shipBackDays),
    confirmHours: String(d.confirmHours),
    interveneWorkDays: String(d.interveneWorkDays),
  }));
  const saveRule = useMutation({
    mutationFn: () =>
      api.saveFastRefundRule({
        enabled: editing!.enabled,
        maxAmount: majorToMinor(editing!.maxAmount),
        withinHours: Number(editing!.withinHours),
        categories: rule.data?.categories ?? [],
        replyHours: Number(editing!.replyHours),
        shipBackDays: Number(editing!.shipBackDays),
        confirmHours: Number(editing!.confirmHours),
        interveneWorkDays: Number(editing!.interveneWorkDays),
      }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["fast-refund"] }); resetRule(); notify.success(c.toastRuleSaved); },
  });

  return (
    <ConfigCard
      title={c.ruleTitle}
      readOnly={!canApprove && (
        <ReadOnlyNotice what={c.ruleReadOnlyWhat} perm="aftersale:refund:approve" note={c.ruleReadOnlyNote} className="mb-3" />
      )}
      notice={c.ruleNotice}
      onSave={() => saveRule.mutate()}
      saving={saveRule.isPending}
      canSave={canApprove}
      updatedAt={rule.data?.updatedAt}
      updatedBy={rule.data?.updatedBy}
    >
      {editing && (
        <>
            <div className="flex items-center gap-3">
              <Switch
                checked={editing.enabled}
                disabled={!canApprove}
                aria-label={c.ariaEnableFastRefund}
                onChange={(v) => setField("enabled", v)}
              />
              <span className="txt-body">{editing.enabled ? c.enabled : c.disabled}</span>
            </div>
            <div className="space-y-1">
              <Label htmlFor="fr-amount" required>{c.fieldMaxAmount}</Label>
              <Input id="fr-amount" className="w-full" disabled={!canApprove} value={editing.maxAmount}
                onChange={(e) => setField("maxAmount", e.target.value)} />
            </div>
            <div className="space-y-1">
              <Label htmlFor="fr-hours" required>{c.fieldWithinHours}</Label>
              <Input id="fr-hours" className="w-full" disabled={!canApprove} value={editing.withinHours}
                onChange={(e) => setField("withinHours", e.target.value)} />
              <p className="txt-caption text-muted-foreground">
                {fill(c.hoursHint, { n: MIN_FAST_REFUND_HOURS })}
              </p>
            </div>

            {/* 时限：与极速退同一份配置，但它们管的是「沉默多久之后由系统替他决定」 */}
            <h3 className="txt-body font-medium pt-2">{c.slaTitle}</h3>
            <div className="space-y-1">
              <Label htmlFor="fr-reply" required>{c.fieldReplyHours}</Label>
              <Input id="fr-reply" className="w-full" disabled={!canApprove} value={editing.replyHours}
                onChange={(e) => setField("replyHours", e.target.value)} />
              <p className="txt-caption text-muted-foreground">{c.replyHint}</p>
            </div>
            <div className="space-y-1">
              <Label htmlFor="fr-shipback" required>{c.fieldShipBackDays}</Label>
              <Input id="fr-shipback" className="w-full" disabled={!canApprove} value={editing.shipBackDays}
                onChange={(e) => setField("shipBackDays", e.target.value)} />
              <p className="txt-caption text-muted-foreground">{c.shipBackHint}</p>
            </div>
            <div className="space-y-1">
              <Label htmlFor="fr-confirm" required>{c.fieldConfirmHours}</Label>
              <Input id="fr-confirm" className="w-full" disabled={!canApprove} value={editing.confirmHours}
                onChange={(e) => setField("confirmHours", e.target.value)} />
              <p className="txt-caption text-muted-foreground">{c.confirmHint}</p>
            </div>
            <div className="space-y-1">
              <Label htmlFor="fr-intervene" required>{c.fieldInterveneWorkDays}</Label>
              <Input id="fr-intervene" className="w-full" disabled={!canApprove}
                value={editing.interveneWorkDays}
                onChange={(e) => setField("interveneWorkDays", e.target.value)} />
              <p className="txt-caption text-muted-foreground">{c.interveneHint}</p>
            </div>
        </>
      )}
    </ConfigCard>
  );
}
