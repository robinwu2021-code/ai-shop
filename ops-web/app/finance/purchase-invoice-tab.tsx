"use client";

// 进项票（供应商开给平台）—— 接 `/ops/purchase-invoices`。
//
// 它决定**平台能不能付款**：应付账款那一页的「票到付款」判的就是这里的状态。
// 所以这两页要一起看 —— 应付卡在「票还没到」时，人要能直接跳到这儿处理。
//
// ⚠️ **抬头对不上不给核验**，而界面必须说清是这个原因。
// 财务看到「不能核验」却不知道为什么，只会去问开票的人，而对方也不知道。
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { money } from "@/lib/utils";
import type { PurchaseInvoice } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { IdCell } from "@/components/ui/misc";
import { RowActions } from "@/components/ui/dropdown-menu";
import { HelpNote } from "@/components/ui/help-note";
import { SectionHeader } from "@/components/ui/section-header";
import type { FinanceCopy } from "./copy";

export function PurchaseInvoiceTab({ c, canVerify }: { c: FinanceCopy; canVerify: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();

  const list = useQuery({
    queryKey: ["purchase-invoices"],
    queryFn: () => api.listPurchaseInvoices(),
  });
  const refresh = () => qc.invalidateQueries({ queryKey: ["purchase-invoices"] });

  const verify = useMutation({ mutationFn: api.verifyPurchaseInvoice, onSuccess: refresh });
  const reject = useMutation({
    mutationFn: (v: { no: string; reason: string }) => api.rejectPurchaseInvoice(v.no, v.reason),
    onSuccess: refresh,
  });

  const subject = (r: PurchaseInvoice) => `${r.invoiceNumber} · ${r.titleName} · ${money(r.amountMinor)}`;
  // 核验通过之后，这张票覆盖的结算单就付得了款了 —— 所以要确认一次
  const askVerify = (r: PurchaseInvoice) => confirm({
    title: c.piVerify, desc: subject(r), confirmText: c.piVerify, action: () => verify.mutateAsync(r.invoiceNo),
  });
  // 驳回原因必填 —— 原样回给商家，不写等于让人猜
  const askReject = (r: PurchaseInvoice) => confirm({
    title: c.piRejectTitle, desc: subject(r), danger: true, confirmText: c.piReject,
    requireReason: true, reasonHint: c.piRejectPlaceholder,
    action: (reason) => reject.mutateAsync({ no: r.invoiceNo, reason }),
  });

  const rows = list.data ?? [];
  const waiting = rows.filter((r) => r.status === "SUBMITTED").length;

  const columns: Column<PurchaseInvoice>[] = [
    {
      header: c.piColInvoice,
      cell: (r) => (
        <div>
          <div className="font-mono txt-body">{r.invoiceNumber}</div>
          <div className="txt-caption text-muted-foreground">{r.invoiceCode} · {r.period}</div>
        </div>
      ),
      width: "12rem",
    },
    {
      header: c.piColTitle,
      cell: (r) => (
        <div>
          <div>{r.titleName}</div>
          {/* 抬头不符是**不能核验的原因**，要摆在抬头旁边而不是藏在按钮的报错里 */}
          {!r.titleMatched && <Badge tone="danger">{c.piTitleMismatch}</Badge>}
          <div className="font-mono txt-caption text-muted-foreground">{r.titleTaxNo}</div>
        </div>
      ),
    },
    { header: c.piColAmount, cell: (r) => money(r.amountMinor), numeric: true, width: "7rem" },
    {
      header: c.piColSettle,
      // 这张票覆盖哪几张结算单 —— 核验通过之后那几张才付得了
      cell: (r) => <div>
        {r.settleDocumentNos?.length
          ? <span className="font-mono txt-caption">{r.settleDocumentNos.join(" ")}</span>
          : <span className="text-muted-foreground">—</span>}
        <details className="txt-caption"><summary>{c.internalSettlementNos}</summary>
          <IdCell value={r.settleNos.join(" ")} />
        </details>
      </div>,
      width: "10rem",
    },
    {
      header: c.piColStatus,
      cell: (r) => (
        <div>
          <Badge tone={r.status === "VERIFIED" ? "default" : r.status === "REJECTED" ? "danger" : "warning"}>
            {c[`purchaseInvoiceStatus_${r.status}` as keyof FinanceCopy] ?? r.status}
          </Badge>
          {r.rejectReason && <div className="txt-caption text-muted-foreground">{r.rejectReason}</div>}
        </div>
      ),
      width: "9rem",
    },
    {
      header: c.colActions,
      cell: (r) => canVerify && r.status === "SUBMITTED" && (
        <div className="flex items-center gap-2">
          {r.titleMatched
            ? <Button size="sm" variant="ghost" onClick={() => void askVerify(r)}>{c.piVerify}</Button>
            : <span className="txt-caption text-muted-foreground">{c.piCannotVerify}</span>}
          <RowActions actions={[{ label: c.piReject, danger: true, onSelect: () => void askReject(r) }]} />
        </div>
      ),
    },
  ];

  return (
    <>
      <SectionHeader title={c.piTitle} summary={c.piSummary.replace("{n}", String(waiting))} />
      <HelpNote className="mb-3">{c.piNotice}</HelpNote>

      <DataTable
        columns={columns} rows={rows} loading={list.isLoading}
        error={list.error} onRetry={() => list.refetch()}
        rowKey={(r) => r.invoiceNo}
        rowClassName={(r) => (r.titleMatched ? undefined : "bg-destructive-tint/20")}
        empty={c.piEmpty}
      />
      {dialog}
    </>
  );
}
