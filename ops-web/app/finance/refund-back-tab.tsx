"use client";

// 退款分账：把已分出去的钱按裁决比例从各方回退。动钱，所以只有一个确认框，不能批量。
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { money } from "@/lib/utils";
import { notify } from "@/lib/notify";
import type { AfterSale } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { DataTable, type Column } from "@/components/ui/data-table";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { HelpNote } from "@/components/ui/help-note";
import { IdCell } from "@/components/ui/misc";
import type { FinanceCopy } from "./copy";

export function RefundBackTab({ c, canExecute }: { c: FinanceCopy; canExecute: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const backs = useQuery({ queryKey: ["refund-backs"], queryFn: () => api.listRefundSplitBacks() });

  const invalidate = () => {
    qc.invalidateQueries({ queryKey: ["settlements"] });
    qc.invalidateQueries({ queryKey: ["refund-backs"] });
    qc.invalidateQueries({ queryKey: ["after-sales"] });
  };

  const execBack = useMutation({
    mutationFn: (asNo: string) => api.executeRefundSplitBack(asNo),
    onSuccess: (result) => { invalidate(); notify.success(result.status === "REFUNDED"
      ? c.toastRefundBack : c.toastRefundPending); },
  });
  const askExecute = (a: AfterSale) => confirm({
    title: fill(c.confirmBackTitle, { no: a.documentNo ?? "" }),
    desc: fill(c.confirmBackDesc, { amount: money(a.refundMinor) }),
    danger: true, confirmText: c.confirmBackOk,
    action: () => execBack.mutateAsync(a.afterSaleNo),
  });

  const columns: Column<AfterSale>[] = [
    { header: c.colAsNo, cell: (a) => a.documentNo ?? "—", numeric: true, align: "start" },
    { header: c.colOrderNo, cell: (a) => <IdCell value={a.orderNo} />, numeric: true, align: "start" },
    { header: c.colMerchant, cell: (a) => a.merchantName },
    { header: c.colRefundAmount, cell: (a) => money(a.refundMinor), numeric: true },
    {
      header: c.colShare,
      // 回退要按裁决时判的比例分摊，所以这里必须显示它 —— 否则财务只能回去翻售后单
      cell: (a) =>
        a.share
          ? fill(c.shareText, { p: a.share.platform, m: a.share.merchant, k: a.share.pickup })
          : <span className="text-[var(--destructive)]">{c.shareUndecided}</span>,
    },
    { header: c.refundExecutionState, cell: (a) => a.refundExecution
      ? [a.refundExecution.status, a.refundExecution.phase, a.refundExecution.errorCode].filter(Boolean).join(" / ")
      : "—", className: "whitespace-normal" },
    { header: c.colVerdict, cell: (a) => a.verdict ?? "—", className: "whitespace-normal", width: "20rem" },
    {
      header: c.colActions,
      cell: (a) =>
        canExecute ? <Button size="sm" variant="ghost" onClick={() => void askExecute(a)}>{c.btnExecuteBack}</Button>
          : <span className="text-muted-foreground">-</span>,
    },
  ];

  return (
    <>
      <HelpNote className="mb-3">{c.refundBackNotice}</HelpNote>
      <DataTable
        columns={columns}
        rows={backs.data ?? []} loading={backs.isLoading}
        error={backs.error} onRetry={() => backs.refetch()}
        rowKey={(a) => a.afterSaleNo}
        empty={c.emptyRefundBack}
      />
      {dialog}
    </>
  );
}
