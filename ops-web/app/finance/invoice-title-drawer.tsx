"use client";

// 平台开票抬头（P0-11）：供应商照着它给平台开票。只有一份，不是列表里某一行的事。
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { useEditableConfig } from "@/lib/use-editable-config";
import { Button } from "@/components/ui/button";
import { Drawer } from "@/components/ui/drawer";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { ErrorState, Skeleton } from "@/components/ui/misc";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import type { FinanceCopy } from "./copy";

export function InvoiceTitleDrawer({ c, canWrite, onClose }: { c: FinanceCopy; canWrite: boolean; onClose: () => void }) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const title = useQuery({ queryKey: ["invoice-title"], queryFn: () => api.getInvoiceTitle() });
  const { form, set: setField } = useEditableConfig(title.data, (d) => ({ ...d }));
  const save = useMutation({
    mutationFn: () => api.saveInvoiceTitle(form!),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["invoice-title"] }); notify.success(c.toastItSaved); onClose(); },
  });

  return (
    <Drawer
      open
      onOpenChange={(o) => !o && onClose()}
      title={c.itTitle}
      footer={canWrite && form ? (
        <>
          <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
          <Button loading={save.isPending} onClick={() => save.mutate()}>{t("common.save")}</Button>
        </>
      ) : null}
    >
      {!canWrite && <ReadOnlyNotice what={c.itTitle} perm="finance:invoice:verify" className="mb-3" />}
      <Notice className="mb-4">{c.itNotice}</Notice>
      {title.error ? <ErrorState error={title.error} onRetry={() => title.refetch()} />
        : !form ? <Skeleton className="h-40 w-full" /> : (
        <div className="space-y-4">
          {/*
            五项全空 = 还没配过（后端默认就是全空，不编假数据）。
            显式说一句，否则一屏空输入框读起来像「加载失败」。
          */}
          {!title.data?.companyName && !title.data?.taxNo && (
            <p className="txt-caption text-muted-foreground">{c.itUnset}</p>
          )}
          <div className="space-y-1">
            <Label htmlFor="it-company" required>{c.itCompany}</Label>
            <Input id="it-company" className="w-full" disabled={!canWrite}
              value={form.companyName} onChange={(e) => setField("companyName", e.target.value)} />
          </div>
          <div className="space-y-1">
            <Label htmlFor="it-tax-no" required>{c.itTaxNo}</Label>
            <Input id="it-tax-no" className="w-full" disabled={!canWrite}
              value={form.taxNo} onChange={(e) => setField("taxNo", e.target.value)} />
          </div>
          <div className="space-y-1">
            <Label htmlFor="it-address">{c.itAddress}</Label>
            <Input id="it-address" className="w-full" disabled={!canWrite}
              value={form.address} onChange={(e) => setField("address", e.target.value)} />
          </div>
          <div className="space-y-1">
            <Label htmlFor="it-phone">{c.itPhone}</Label>
            <Input id="it-phone" className="w-full" disabled={!canWrite}
              value={form.phone} onChange={(e) => setField("phone", e.target.value)} />
          </div>
          <div className="space-y-1">
            <Label htmlFor="it-bank">{c.itBank}</Label>
            <Input id="it-bank" className="w-full" disabled={!canWrite}
              value={form.bankAccount} onChange={(e) => setField("bankAccount", e.target.value)} />
          </div>
        </div>
      )}
    </Drawer>
  );
}
