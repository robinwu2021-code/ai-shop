"use client";

// 新增一个费率版本。费率只增不改：调价就是插一个新版本，旧版本永久保留。
import { percentOfBp } from "@ai-shop/core/money";
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { BusinessMode, FeeTrafficSource } from "@/lib/types";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import type { FinanceCopy } from "./copy";

/** 费率以万分比存，展示成百分比 —— 财务说的是「5%」不是「500 个万分点」。 */
export const pct = percentOfBp;

export const FEE_MODES: BusinessMode[] = ["THIRD_PARTY", "SELF_OPERATED"];
export const FEE_SOURCES: FeeTrafficSource[] = ["MERCHANT_OWNED", "PLATFORM"];

export const feeLabels = (c: FinanceCopy): {
  modes: Record<BusinessMode, string>; sources: Record<FeeTrafficSource, string>;
} => ({
  modes: { SELF_OPERATED: c.frModeSelfOperated, THIRD_PARTY: c.frModeThirdParty },
  sources: { MERCHANT_OWNED: c.trafficMerchantOwned, PLATFORM: c.trafficPlatform },
});

export function FeeRuleDialog({ c, onClose }: { c: FinanceCopy; onClose: () => void }) {
  const qc = useQueryClient();
  const labels = feeLabels(c);
  const [form, setForm] = useState({
    mode: "THIRD_PARTY" as BusinessMode, source: "PLATFORM" as FeeTrafficSource, rate: "", from: "", remark: "",
  });
  const add = useMutation({
    mutationFn: () =>
      api.addFeeRule({
        businessMode: form.mode,
        trafficSource: form.source,
        rateBp: Number(form.rate),
        // 留空 = 立即生效；填了就是预约生效
        effectiveFrom: form.from ? Date.parse(form.from) : undefined,
        remark: form.remark || undefined,
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["fee-rules"] });
      qc.invalidateQueries({ queryKey: ["fee-rates-now"] });
      notify.success(c.frToastAdded);
      onClose();
    },
  });
  return (
    <FormDialog open title={c.frAddTitle} onClose={onClose}
      submitText={c.frAdd} submitting={add.isPending} disabled={!form.rate} onSubmit={() => add.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="fr-mode">{c.frColMode}</Label>
        <Select id="fr-mode" className="w-full" value={form.mode}
          onChange={(e) => setForm((p) => ({ ...p, mode: e.target.value as BusinessMode }))}>
          {FEE_MODES.map((m) => <option key={m} value={m}>{labels.modes[m]}</option>)}
        </Select>
      </div>
      <div className="space-y-1">
        <Label htmlFor="fr-source">{c.frColSource}</Label>
        <Select id="fr-source" className="w-full" value={form.source}
          onChange={(e) => setForm((p) => ({ ...p, source: e.target.value as FeeTrafficSource }))}>
          {FEE_SOURCES.map((s) => <option key={s} value={s}>{labels.sources[s]}</option>)}
        </Select>
      </div>
      <div className="space-y-1">
        <Label htmlFor="fr-rate" required>{c.frFieldRate}</Label>
        <Input id="fr-rate" className="w-full" value={form.rate}
          onChange={(e) => setForm((p) => ({ ...p, rate: e.target.value }))} />
        <p className="txt-caption text-muted-foreground">= {pct(Number(form.rate) || 0)}</p>
      </div>
      <div className="space-y-1">
        <Label htmlFor="fr-from">{c.frFieldFrom}</Label>
        <Input id="fr-from" className="w-full" type="datetime-local" value={form.from}
          onChange={(e) => setForm((p) => ({ ...p, from: e.target.value }))} />
        <p className="txt-caption text-muted-foreground">{c.frFromHint}</p>
      </div>
      <div className="space-y-1">
        <Label htmlFor="fr-remark">{c.frFieldRemark}</Label>
        <Input id="fr-remark" className="w-full" value={form.remark}
          onChange={(e) => setForm((p) => ({ ...p, remark: e.target.value }))} />
        <p className="txt-caption text-muted-foreground">{c.frRemarkHint}</p>
      </div>
    </FormDialog>
  );
}
