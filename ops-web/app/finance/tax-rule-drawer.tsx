"use client";

// 个税代扣规则：起征点与税率，只有一份。
import { bpToPercent, majorToMinor, minorToMajor, percentToBp } from "@ai-shop/core/money";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { fmtTime } from "@/lib/utils";
import { MAX_TAX_RATE } from "@/lib/constants";
import { useEditableConfig } from "@/lib/use-editable-config";
import { Button } from "@/components/ui/button";
import { Drawer } from "@/components/ui/drawer";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { ErrorState, Skeleton } from "@/components/ui/misc";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import type { FinanceCopy } from "./copy";

export function TaxRuleDrawer({ c, canWrite, onClose }: { c: FinanceCopy; canWrite: boolean; onClose: () => void }) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const rule = useQuery({ queryKey: ["tax-rule"], queryFn: () => api.getTaxRule() });
  const { form, set: setField } = useEditableConfig(rule.data, (d) => ({
    threshold: String(minorToMajor(d.threshold)),
    rate: String(bpToPercent(d.rate)),
  }));
  const save = useMutation({
    mutationFn: () => api.saveTaxRule({
      threshold: majorToMinor(form!.threshold),
      rate: percentToBp(form!.rate),
    }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["tax-rule"] }); notify.success(c.toastTaxSaved); onClose(); },
  });

  return (
    <Drawer
      open
      onOpenChange={(o) => !o && onClose()}
      title={c.taxTitle}
      footer={canWrite && form ? (
        <>
          <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
          <Button loading={save.isPending} onClick={() => save.mutate()}>{t("common.save")}</Button>
        </>
      ) : null}
    >
      {!canWrite && <ReadOnlyNotice what={c.taxReadOnlyWhat} perm="finance:invoice:verify" className="mb-3" />}
      <Notice className="mb-4">{c.taxNotice}</Notice>
      {rule.error ? <ErrorState error={rule.error} onRetry={() => rule.refetch()} />
        : !form ? <Skeleton className="h-40 w-full" /> : (
        <div className="space-y-4">
          <div className="space-y-1">
            <Label htmlFor="tax-threshold" required>{c.fieldThreshold}</Label>
            <Input id="tax-threshold" className="w-full" disabled={!canWrite} value={form.threshold}
              onChange={(e) => setField("threshold", e.target.value)} />
            <p className="txt-caption text-muted-foreground">{c.thresholdHint}</p>
          </div>
          <div className="space-y-1">
            <Label htmlFor="tax-rate" required>{c.fieldTaxRate}</Label>
            <Input id="tax-rate" className="w-full" disabled={!canWrite} value={form.rate}
              onChange={(e) => setField("rate", e.target.value)} />
            <p className="txt-caption text-muted-foreground">{fill(c.taxRateHint, { n: bpToPercent(MAX_TAX_RATE) })}</p>
          </div>
          {rule.data?.updatedAt && (
            <p className="txt-caption text-muted-foreground">
              {t("card.updatedByWho", { time: fmtTime(rule.data.updatedAt), who: rule.data.updatedBy })}
            </p>
          )}
        </div>
      )}
    </Drawer>
  );
}
