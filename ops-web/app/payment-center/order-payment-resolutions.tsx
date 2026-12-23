"use client";
// 订单迟到款人工队列（ai-shop `/ops/order-payment-resolutions`）：订单取消或关单后才到账的钱，核对后按原单退款，不恢复订单。
import { useId, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type { OrderPaymentResolutionRow as Row } from "@/lib/api/contracts/payops";
import { useCan } from "@/lib/use-can";
import { useCopy } from "@/lib/use-copy";
import { money } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Select } from "@/components/ui/input";
import { DataTable } from "@/components/ui/data-table";
import { Notice } from "@/components/ui/notice";
import { FormDialog } from "@/components/ui/form-dialog";
import { useFinancialLock } from "@/lib/financial-lock";
import { notify } from "@/lib/notify";
import { ORDER_PAYMENT_RESOLUTIONS_COPY } from "./order-payment-resolutions-copy";

export function OrderPaymentResolutions() {
  const m = useCopy(ORDER_PAYMENT_RESOLUTIONS_COPY);
  const can = useCan();
  const qc = useQueryClient();
  const [status, setStatus] = useState("MANUAL_REQUIRED");
  const list = useQuery({ queryKey: ["order-payment-resolutions", status],
    queryFn: () => api.orderPaymentResolutions(status || undefined), enabled: can("pay:order:view") });
  const [target, setTarget] = useState<Row | null>(null);
  const columns = [
    { header: m.orderNo, cell: (r: Row) => r.payNo },
    { header: m.paymentNo, cell: (r: Row) => r.paymentNo },
    { header: m.amount, cell: (r: Row) => money(r.amountMinor, r.currency) },
    { header: m.reason, cell: (r: Row) => r.reason },
    { header: m.status, cell: (r: Row) => r.status === "RESOLVED" ? m.stResolved
      : r.status === "REFUNDING" ? m.stRefunding : m.stManual },
    { header: m.refund,
      cell: (r: Row) => [r.refundNo, r.refundErrorCode].filter(Boolean).join(" / ") || "—" },
    { header: m.actions, cell: (r: Row) => r.canRefund && can("pay:order:manage")
      ? <Button size="sm" onClick={() => setTarget(r)}>{r.refundNo ? m.resume : m.refundAction}</Button>
      : null },
  ];
  if (!can("pay:order:view")) return null;
  return <section className="space-y-3">
    <h2 className="font-semibold">{m.title}</h2>
    <Notice>{m.note}</Notice>
    <Select className="max-w-60" value={status} onChange={(e) => setStatus(e.target.value)}>
      <option value="MANUAL_REQUIRED">{m.fManual}</option>
      <option value="REFUNDING">{m.stRefunding}</option>
      <option value="RESOLVED">{m.stResolved}</option>
      <option value="">{m.all}</option>
    </Select>
    <DataTable columns={columns} rows={list.data} loading={list.isPending} error={list.error}
      onRetry={() => void list.refetch()} rowKey={(r) => `${r.payNo}/${r.paymentNo}`}
      empty={m.empty} />
    {target && <RefundDialog row={target} onClose={() => {
      setTarget(null);
      void qc.invalidateQueries({ queryKey: ["order-payment-resolutions"] });
    }} />}
  </section>;
}

/**
 * 退这一笔迟到款。请求报错时退款单可能已经建了，所以一律锁住，查过原记录才放开。
 * 后端按原支付号固定退款单号、先查后退，查到「没建」之后原样重试不会退两次。
 */
function RefundDialog({ row, onClose }: { row: Row; onClose: () => void }) {
  const m = useCopy(ORDER_PAYMENT_RESOLUTIONS_COPY);
  const [unknown, setUnknown] = useState(false);
  const finish = (r: Row) => {
    if (r.status === "RESOLVED") notify.success(m.stResolved);
    else notify.info(m.accepted);
    onClose();
  };
  const refund = useMutation({
    mutationFn: () => api.refundOrderPaymentResolution(row.payNo, row.paymentNo),
    onSuccess: finish,
    onError: () => { lookup.reset(); setUnknown(true); },
  });
  const lookup = useMutation({
    mutationFn: async () => {
      const found = (await api.orderPaymentResolutions()).find((r) => r.payNo === row.payNo && r.paymentNo === row.paymentNo);
      if (!found) throw new Error(m.lookupMissing);
      return found;
    },
    onSuccess: (r) => { if (r.refundNo || r.status === "RESOLVED") finish(r); else setUnknown(false); },
  });
  useFinancialLock(useId(), refund.isPending || unknown);
  const error = lookup.error ?? refund.error;
  return <FormDialog open onClose={onClose} title={row.refundNo ? m.resume : m.refundAction} desc={`${row.payNo} / ${row.paymentNo}`}
    submitText={lookup.isSuccess ? m.retry : row.refundNo ? m.resume : m.refundAction}
    onSubmit={() => refund.mutate()} submitting={refund.isPending} locked={unknown}>
    <p className="txt-body">{m.amount}：{money(row.amountMinor, row.currency)}</p>
    <Notice>{m.confirm}</Notice>
    {error && <Notice tone="warning">{error.message}</Notice>}
    {unknown && <>
      <Notice tone="warning">{m.unknown}</Notice>
      <Button variant="outline" loading={lookup.isPending} onClick={() => lookup.mutate()}>{m.lookup}</Button>
    </>}
    {!unknown && lookup.isSuccess && !refund.isPending && <Notice>{m.absent}</Notice>}
  </FormDialog>;
}
