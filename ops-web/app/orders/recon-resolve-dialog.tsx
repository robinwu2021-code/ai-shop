"use client";

// 处置一条对账差异。CHANNEL_ONLY 必须选补单或退款；其余类型只写结论 ——
// 它们没有「补单」的语义，带上 action 会被服务端拒绝。
import { useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { money } from "@/lib/utils";
import type { ReconDiff, RecoverAction } from "@/lib/types";
import { FormDialog } from "@/components/ui/form-dialog";
import { Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import type { OrdersCopy } from "./copy";

export function ReconResolveDialog({ c, diff, onClose, onDone }: {
  c: OrdersCopy; diff: ReconDiff; onClose: () => void; onDone: () => void;
}) {
  const [form, setForm] = useState<{ action: RecoverAction | ""; resolution: string }>({ action: "", resolution: "" });
  const needAction = diff.type === "CHANNEL_ONLY";
  const resolve = useMutation({
    mutationFn: () => api.resolveReconDiff({
      diffNo: diff.diffNo, action: form.action || undefined, resolution: form.resolution,
    }),
    onSuccess: () => { notify.success(c.toastResolved); onDone(); },
  });
  return (
    <FormDialog open title={c.resolveTitle} desc={diff.diffNo} onClose={onClose}
      submitText={c.btnResolve} submitting={resolve.isPending}
      disabled={!form.resolution.trim() || (needAction && !form.action)} onSubmit={() => resolve.mutate()}>
      {needAction && (
        <div className="space-y-1">
          <Label htmlFor="rc-action" required>{c.fieldAction}</Label>
          <Select id="rc-action" className="w-full" value={form.action}
            onChange={(e) => setForm((p) => ({ ...p, action: e.target.value as RecoverAction | "" }))}>
            <option value="">{c.actionPick}</option>
            <option value="CREATE_ORDER">{c.actionCreateOrder}</option>
            <option value="REFUND">{c.actionRefund}</option>
          </Select>
          <p className="txt-caption text-muted-foreground">
            {fill(c.actionHint, { amount: money(diff.channelAmount) })}
          </p>
        </div>
      )}
      <div className="space-y-1">
        <Label htmlFor="rc-resolution" required>{c.fieldResolution}</Label>
        <Textarea id="rc-resolution" value={form.resolution}
          onChange={(v) => setForm((p) => ({ ...p, resolution: v }))} placeholder={c.resolutionPlaceholder} />
      </div>
    </FormDialog>
  );
}
