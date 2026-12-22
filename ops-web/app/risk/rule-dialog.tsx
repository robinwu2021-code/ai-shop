"use client";

// 编辑一类风险的拦截规则：阈值与自动拦截是同一条记录，一次提交。
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { notify } from "@/lib/notify";
import type { RiskRule } from "@/lib/types";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Switch } from "@/components/ui/switch";
import type { RiskCopy } from "./copy";

export function RuleDialog({ c, rule, typeLabel, onClose }: {
  c: RiskCopy; rule: RiskRule; typeLabel: string; onClose: () => void;
}) {
  const qc = useQueryClient();
  const [form, setForm] = useState({ threshold: String(rule.threshold), autoBlock: rule.autoBlock });
  const save = useMutation({
    mutationFn: () => api.saveRiskRule(rule.type, Number(form.threshold), form.autoBlock),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["risk-rules"] });
      notify.success(c.toastRuleSaved);
      onClose();
    },
  });
  return (
    <FormDialog open title={c.ruleEditTitle} desc={typeLabel} onClose={onClose}
      submitText={c.save} submitting={save.isPending} onSubmit={() => save.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="rk-threshold" required>{c.fieldThreshold}</Label>
        <Input id="rk-threshold" className="w-full" value={form.threshold}
          onChange={(e) => setForm((p) => ({ ...p, threshold: e.target.value }))} />
      </div>
      <div className="flex items-center gap-2">
        <Switch checked={form.autoBlock} aria-label={fill(c.ariaAutoBlock, { type: typeLabel })}
          onChange={(v) => setForm((p) => ({ ...p, autoBlock: v }))} />
        <span className="txt-body">{c.autoBlock}</span>
      </div>
    </FormDialog>
  );
}
