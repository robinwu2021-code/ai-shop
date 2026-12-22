"use client";

// 发票与个税（矩阵 P-12.2.2 / 12.2.3）。
//
// 两件事同页，因为它们回答的是同一个问题的两半：「这笔钱在税上怎么算」——
// 开票是对外的凭证，代扣是对内的扣除。分两页会让人以为可以只做一半。
//
// 页面主体只有开票申请这一张表；平台抬头与个税规则是两份配置，从工具条打开各自的抽屉。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { fmtTime, money } from "@/lib/utils";
import type { InvoiceRequest, InvoiceStatus } from "@/lib/types";
import { usePaging } from "@/lib/use-paging";
import { type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { FilterSelect } from "@/components/ui/filter-select";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { HelpNote } from "@/components/ui/help-note";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { PagedTable } from "@/components/ui/paged-table";
import { SingleFieldDialog } from "./single-field-dialog";
import { InvoiceTitleDrawer } from "./invoice-title-drawer";
import { TaxRuleDrawer } from "./tax-rule-drawer";
import type { FinanceCopy } from "./copy";

const useInvoiceStatusMap = (c: FinanceCopy): StatusMap<InvoiceStatus> => ({
  PENDING: { label: c.ivPending, tone: "warning" },
  ISSUED: { label: c.ivIssued, tone: "success" },
  REJECTED: { label: c.ivRejected, tone: "muted" },
});

export function InvoiceTab({ c, canWrite }: { c: FinanceCopy; canWrite: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const statusMap = useInvoiceStatusMap(c);
  const [keyword, setKeyword] = useState("");
  const [status, setStatus] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [current, setCurrent] = useState<InvoiceRequest | null>(null);
  const [issuing, setIssuing] = useState<InvoiceRequest | null>(null);
  const [config, setConfig] = useState<"title" | "tax" | null>(null);

  const q = { keyword, status, page, size };
  const list = useQuery({ queryKey: ["invoices", q], queryFn: () => api.listInvoiceRequests(q) });

  const done = () => { qc.invalidateQueries({ queryKey: ["invoices"] }); setCurrent(null); setIssuing(null); };
  const issue = useMutation({
    mutationFn: (v: { invoiceNo: string; serialNo: string }) => api.issueInvoice(v),
    onSuccess: () => { done(); notify.success(c.toastIvIssued); },
  });
  const reject = useMutation({
    mutationFn: (v: { invoiceNo: string; reason: string }) => api.rejectInvoice(v),
    onSuccess: () => { done(); notify.success(c.toastIvRejected); },
  });

  const askReject = (i: InvoiceRequest) => confirm({
    title: fill(c.invoiceRejectTitle, { no: i.documentNo ?? "" }), desc: `${i.merchantName} · ${money(i.amount)}`,
    danger: true, confirmText: c.btnRejectInvoice,
    requireReason: true, reasonHint: c.ivRejectPlaceholder,
    action: (reason) => reject.mutateAsync({ invoiceNo: i.invoiceNo, reason }),
  });
  // 开票 / 驳回：后端判 finance:invoice:verify，持 read 码只能看
  const canDecide = (i: InvoiceRequest) => canWrite && i.status === "PENDING";

  const columns: Column<InvoiceRequest>[] = [
    { header: c.colInvoiceNo, cell: (i) => i.documentNo ?? "—", numeric: true, align: "start" },
    { header: c.colMerchant, cell: (i) => i.merchantName },
    { header: c.colPeriod, cell: (i) => i.period },
    { header: c.colTitleType, cell: (i) => (i.titleType === "COMPANY" ? c.titleCompany : c.titlePersonal) },
    { header: c.colTitle, cell: (i) => i.title },
    {
      header: c.colIvAmount,
      // 超过已结算金额的直接标红：这条不是"待确认"，是不能开
      cell: (i) => (i.amount > i.settledAmount ? <Badge tone="danger">{money(i.amount)}</Badge> : money(i.amount)),
      numeric: true,
    },
    { header: c.colSettled, cell: (i) => money(i.settledAmount), numeric: true },
    { header: c.colIvStatus, cell: (i) => <StatusBadge map={statusMap} value={i.status} /> },
    {
      header: c.colActions,
      cell: (i) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setCurrent(i)}>{c.actionView}</Button>
          {canDecide(i) && <Button size="sm" variant="ghost" onClick={() => setIssuing(i)}>{c.actionIssue}</Button>}
          <RowActions actions={[canDecide(i) && { label: c.btnRejectInvoice, danger: true, onSelect: () => void askReject(i) }]} />
        </div>
      ),
    },
  ];

  /** 不能开的两种情况。详情里看得到，开票弹窗里也要再看到一次 */
  const warnings = (i: InvoiceRequest) => (
    <>
      {i.amount > i.settledAmount && <p className="txt-caption text-destructive">{c.warnOverSettled}</p>}
      {i.titleType === "COMPANY" && !i.taxNo && <p className="txt-caption text-destructive">{c.warnMissingTaxNo}</p>}
    </>
  );

  return (
    <>
      <HelpNote className="mb-3">{c.invoiceNotice}</HelpNote>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchInvoice}>
        <FilterSelect aria-label={c.filterIvStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }}
          options={statusMap} allLabel={c.filterIvStatusAll} />
        <div className="ms-auto flex gap-2">
          <Button size="sm" variant="outline" onClick={() => setConfig("title")}>{c.itTitle}</Button>
          <Button size="sm" variant="outline" onClick={() => setConfig("tax")}>{c.taxTitle}</Button>
        </div>
      </Toolbar>
      <PagedTable
        query={list}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={list.isLoading}
        columns={columns}
        rowKey={(i) => i.invoiceNo}
        empty={c.emptyInvoice}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current ? fill(c.invoiceTitle, { no: current.documentNo ?? "" }) : ""}
        desc={current ? statusMap[current.status].label : undefined}
        width="w-[560px]"
        footer={current && canDecide(current) ? (
          <>
            <Button variant="destructive" onClick={() => void askReject(current)}>{c.btnRejectInvoice}</Button>
            <Button onClick={() => setIssuing(current)}>{c.actionIssue}</Button>
          </>
        ) : null}
      >
        {current && (
          <div>
            <DrawerSection first title={c.secIvOverview}>
              <FieldGrid>
                <Field className="mb-3" label={c.colMerchant}>{current.merchantName}</Field>
                <Field className="mb-3" label={c.colPeriod}>{current.period}</Field>
                <Field className="mb-3" label={c.colTitleType}>
                  {current.titleType === "COMPANY" ? c.titleCompany : c.titlePersonal}
                </Field>
                <Field className="mb-3" label={c.colTaxNo}>{current.taxNo ?? c.none}</Field>
                <Field className="mb-3" label={c.colIvAmount}>{money(current.amount)}</Field>
                <Field className="mb-3" label={c.colSettled}>{money(current.settledAmount)}</Field>
              </FieldGrid>
              {warnings(current)}
            </DrawerSection>

            {current.serialNo && (
              <DrawerSection title={c.secIssued}>
                <Field className="mb-0" label={c.fieldSerialNo}>{current.serialNo}</Field>
                <p className="mt-1 txt-caption text-muted-foreground">
                  {current.decidedAt ? fmtTime(current.decidedAt) : c.none}
                </p>
              </DrawerSection>
            )}

            {current.remark && (
              <DrawerSection title={c.secIvRemark}>
                <p className="txt-body">{current.remark}</p>
              </DrawerSection>
            )}
          </div>
        )}
      </Drawer>

      {issuing && (
        <SingleFieldDialog title={c.secIssue} desc={`${issuing.documentNo ?? ""} · ${issuing.title} · ${money(issuing.amount)}`}
          label={c.fieldSerialNo} placeholder={c.serialPlaceholder} hint={c.serialHint}
          submitText={c.btnIssueInvoice} submitting={issue.isPending} onClose={() => setIssuing(null)}
          onSubmit={(serialNo) => issue.mutate({ invoiceNo: issuing.invoiceNo, serialNo })}>
          {warnings(issuing)}
        </SingleFieldDialog>
      )}
      {config === "title" && <InvoiceTitleDrawer c={c} canWrite={canWrite} onClose={() => setConfig(null)} />}
      {config === "tax" && <TaxRuleDrawer c={c} canWrite={canWrite} onClose={() => setConfig(null)} />}
      {dialog}
    </>
  );
}
