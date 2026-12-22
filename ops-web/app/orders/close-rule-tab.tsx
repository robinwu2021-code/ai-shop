"use client";

// 关单规则：只有一份配置，没有列表。
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useEditableConfig } from "@/lib/use-editable-config";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { MAX_UNPAID_CLOSE_MINUTES, MIN_UNPAID_CLOSE_MINUTES } from "@/lib/constants";
import { ConfigCard } from "@/components/ui/config-card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Switch } from "@/components/ui/switch";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import type { OrdersCopy } from "./copy";

export function CloseRuleTab({ c, canPay }: { c: OrdersCopy; canPay: boolean }) {
  const qc = useQueryClient();
  const rule = useQuery({ queryKey: ["close-rule"], queryFn: () => api.getCloseRule() });
  const { form, set: setField, reset } = useEditableConfig(rule.data, (d) => ({
    unpaidMinutes: String(d.unpaidMinutes),
    remindBeforeMinutes: String(d.remindBeforeMinutes),
    autoRefundOnLateCallback: d.autoRefundOnLateCallback,
  }));
  const save = useMutation({
    mutationFn: () =>
      api.saveCloseRule({
        unpaidMinutes: Number(form!.unpaidMinutes),
        remindBeforeMinutes: Number(form!.remindBeforeMinutes),
        autoRefundOnLateCallback: form!.autoRefundOnLateCallback,
      }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["close-rule"] }); reset(); notify.success(c.toastCloseSaved); },
  });

  if (!form) return null;
  return (
    <ConfigCard
      title={c.closeTitle}
      readOnly={!canPay && <ReadOnlyNotice what={c.closeReadOnlyWhat} perm="order:pay:repair" className="mb-3" />}
      notice={c.closeNotice}
      onSave={() => save.mutate()}
      saving={save.isPending}
      canSave={canPay}
      updatedAt={rule.data?.updatedAt}
      updatedBy={rule.data?.updatedBy}
    >
      <div className="space-y-1">
        <Label htmlFor="cl-unpaid" required>{c.fieldUnpaidMinutes}</Label>
        <Input id="cl-unpaid" className="w-full" disabled={!canPay} value={form.unpaidMinutes}
          onChange={(e) => setField("unpaidMinutes", e.target.value)} />
        <p className="txt-caption text-muted-foreground">
          {fill(c.unpaidHint, { min: MIN_UNPAID_CLOSE_MINUTES, max: MAX_UNPAID_CLOSE_MINUTES })}
        </p>
      </div>
      <div className="space-y-1">
        <Label htmlFor="cl-remind" required>{c.fieldRemindBefore}</Label>
        <Input id="cl-remind" className="w-full" disabled={!canPay} value={form.remindBeforeMinutes}
          onChange={(e) => setField("remindBeforeMinutes", e.target.value)} />
        <p className="txt-caption text-muted-foreground">{c.remindHint}</p>
      </div>
      <div className="space-y-1">
        <div className="flex items-center gap-3">
          <Switch checked={form.autoRefundOnLateCallback} disabled={!canPay}
            aria-label={c.fieldAutoRefund}
            onChange={(v) => setField("autoRefundOnLateCallback", v)} />
          <span className="txt-body">{c.fieldAutoRefund}</span>
        </div>
        <p className="txt-caption text-muted-foreground">{c.autoRefundHint}</p>
      </div>
    </ConfigCard>
  );
}
