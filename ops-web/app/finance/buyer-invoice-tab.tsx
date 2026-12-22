"use client";

// 买家的开票申请 —— 接 `/ops/invoice-requests`。
//
// ⚠️ **这个域里有三张名字很近的「票」，别混：**
//   · 进项票（`/ops/purchase-invoices`）  供应商 → 平台，决定平台能不能付款
//   · 商家开票申请（`/ops/finance/invoices`）平台 → 商家，服务费发票
//   · **本页**（`/ops/invoice-requests`）  平台 → 买家，决定买家能不能报销
//
// 本页按**订单**走，另两个按主体与账期走 —— 这是最快分辨它们的判据。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { money } from "@/lib/utils";
import type { BuyerInvoiceRequest } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { HelpNote } from "@/components/ui/help-note";
import { SectionHeader } from "@/components/ui/section-header";
import { SingleFieldDialog } from "./single-field-dialog";
import type { FinanceCopy } from "./copy";

export function BuyerInvoiceTab({ c, canIssue }: { c: FinanceCopy; canIssue: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const [issuing, setIssuing] = useState<BuyerInvoiceRequest | null>(null);

  const list = useQuery({
    queryKey: ["buyer-invoice-requests"],
    queryFn: () => api.listBuyerInvoiceRequests(),
  });
  const refresh = () => qc.invalidateQueries({ queryKey: ["buyer-invoice-requests"] });
  const done = () => { setIssuing(null); refresh(); };

  const issued = useMutation({
    mutationFn: (v: { no: string; invoiceNo: string }) => api.markBuyerInvoiceIssued(v.no, v.invoiceNo),
    onSuccess: done,
  });
  const reject = useMutation({
    mutationFn: (v: { no: string; reason: string }) => api.rejectBuyerInvoiceRequest(v.no, v.reason),
    onSuccess: done,
  });

  const askReject = (r: BuyerInvoiceRequest) => confirm({
    title: c.brRejectTitle, desc: `${r.orderNo} · ${r.title}`, danger: true, confirmText: c.brReject,
    requireReason: true, reasonHint: c.brRejectPlaceholder,
    action: (reason) => reject.mutateAsync({ no: r.requestNo, reason }),
  });

  const rows = list.data ?? [];
  const waiting = rows.filter((r) => r.status === "PENDING").length;

  const columns: Column<BuyerInvoiceRequest>[] = [
    {
      header: c.brColOrder,
      cell: (r) => (
        <div>
          <div className="font-mono txt-body">{r.orderNo}</div>
          <div className="txt-caption text-muted-foreground">{r.documentNo ?? "—"}</div>
        </div>
      ),
      width: "13rem",
    },
    {
      header: c.brColTitle,
      cell: (r) => (
        <div>
          <div>{r.title}</div>
          <div className="txt-caption text-muted-foreground">
            {c[`titleType_${r.titleType}` as keyof FinanceCopy] ?? r.titleType}
            {/* 公司抬头没税号是开不出来的，摆在这儿而不是等提交时报错 */}
            {r.titleType === "COMPANY" && !r.taxNo && (
              <Badge tone="danger">{c.brNoTaxNo}</Badge>
            )}
            {r.taxNo && <span className="ml-1 font-mono txt-caption">{r.taxNo}</span>}
          </div>
        </div>
      ),
    },
    { header: c.brColAmount, cell: (r) => money(r.amountMinor), numeric: true, width: "7rem" },
    {
      header: c.brColStatus,
      cell: (r) => (
        <div>
          <Badge tone={r.status === "ISSUED" ? "default" : r.status === "REJECTED" ? "danger" : "warning"}>
            {c[`buyerInvoiceStatus_${r.status}` as keyof FinanceCopy] ?? r.status}
          </Badge>
          {r.invoiceNo && <div className="font-mono txt-caption text-muted-foreground">{r.invoiceNo}</div>}
          {r.rejectReason && <div className="txt-caption text-muted-foreground">{r.rejectReason}</div>}
        </div>
      ),
      width: "10rem",
    },
    {
      header: c.colActions,
      cell: (r) => canIssue && r.status === "PENDING" && (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setIssuing(r)}>{c.brMarkIssued}</Button>
          <RowActions actions={[{ label: c.brReject, danger: true, onSelect: () => void askReject(r) }]} />
        </div>
      ),
    },
  ];

  return (
    <>
      <SectionHeader title={c.brTitle} summary={c.brSummary.replace("{n}", String(waiting))} />
      <HelpNote className="mb-3">{c.brNotice}</HelpNote>

      <DataTable
        columns={columns} rows={rows} loading={list.isLoading}
        error={list.error} onRetry={() => list.refetch()}
        rowKey={(r) => r.requestNo}
        empty={c.brEmpty}
      />
      {issuing && (
        <SingleFieldDialog title={c.brMarkIssued} desc={`${issuing.orderNo} · ${issuing.title} · ${money(issuing.amountMinor)}`}
          label={c.brInvoiceNoPlaceholder} submitText={c.confirm} submitting={issued.isPending} onClose={() => setIssuing(null)}
          onSubmit={(invoiceNo) => issued.mutate({ no: issuing.requestNo, invoiceNo })} />
      )}
      {dialog}
    </>
  );
}
