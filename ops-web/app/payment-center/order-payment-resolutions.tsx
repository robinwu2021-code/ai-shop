"use client";
// 订单迟到款人工队列（ai-shop `/ops/order-payment-resolutions`）：订单取消或关单后才到账的钱，核对后按原单退款，不恢复订单。
import { useState } from "react";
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
import { ORDER_PAYMENT_RESOLUTIONS_COPY } from "./order-payment-resolutions-copy";

export function OrderPaymentResolutions() {
  const m = useCopy(ORDER_PAYMENT_RESOLUTIONS_COPY);
  const can = useCan();
  const qc = useQueryClient();
  const [status, setStatus] = useState("MANUAL_REQUIRED");
  const list = useQuery({ queryKey: ["order-payment-resolutions", status],
    queryFn: () => api.orderPaymentResolutions(status || undefined), enabled: can("pay:order:view") });
  const refund = useMutation({
    mutationFn: (row: Row) =>
      api.refundOrderPaymentResolution(row.payNo, row.paymentNo),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["order-payment-resolutions"] }),
  });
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
      ? <Button size="sm" disabled={refund.isPending} onClick={() => {
        if (window.confirm(m.confirm)) {
          refund.mutate(r);
        }
      }}>{r.refundNo ? m.resume : m.refundAction}</Button>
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
    {refund.error && <Notice tone="warning">{refund.error.message}</Notice>}
    <DataTable columns={columns} rows={list.data} loading={list.isPending} error={list.error}
      onRetry={() => void list.refetch()} rowKey={(r) => `${r.payNo}/${r.paymentNo}`}
      empty={m.empty} />
  </section>;
}
