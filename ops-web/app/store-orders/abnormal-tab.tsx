"use client";

// 异常收款：付清后又到的重复款、多收的、取消后才到的。这里只看原因与处理状态，不做退回。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { STORE_PAYMENT_LIST_LIMIT, type AbnormalPayment, type AbnormalPaymentStatus } from "@/lib/api/contracts/store-order";
import { fill } from "@/lib/use-copy";
import { fmtTime, money } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Input, Select } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Drawer, DrawerFooter, Field, FieldGrid } from "@/components/ui/drawer";
import { IdCell, Pagination } from "@/components/ui/misc";
import { channelLabel, labelOf, type StoreOrdersCopy } from "./copy";
import { ValueBadge, useLocalList } from "./kit";
import { StoreOrderDetailDrawer } from "./order-detail";

const STATUSES: readonly AbnormalPaymentStatus[] = ["PENDING", "RETURNED"];
/** 处理状态由「退回时间有没有」得出：列表接口按这个分待退回、已退回 */
const handled = (r: AbnormalPayment): AbnormalPaymentStatus => (r.returnedAt ? "RETURNED" : "PENDING");

export function AbnormalTab({ c }: { c: StoreOrdersCopy }) {
  const [status, setStatus] = useState<AbnormalPaymentStatus>("PENDING");
  const [selected, setSelected] = useState<AbnormalPayment | null>(null);
  const [orderNo, setOrderNo] = useState<string | null>(null);
  const q = useQuery({ queryKey: ["abnormal-payments", status], queryFn: () => api.listAbnormalPayments(status) });
  const list = useLocalList(q.data, (r) => [r.storeNo, r.merchantNo, r.storeOrderNo, r.payOrderNo, r.refundNo]);
  const openOrder = (no: string) => { setSelected(null); setOrderNo(no); };

  const cols: Column<AbnormalPayment>[] = [
    { header: c.colPayOrderNo, cell: (r) => <IdCell value={r.payOrderNo} /> },
    { header: c.colReason, cell: (r) => <ValueBadge c={c} prefix="reason" value={r.reason} /> },
    { header: c.colStore, cell: (r) => <>{r.storeNo}<br /><span className="txt-caption text-muted-foreground">{r.merchantNo}</span></> },
    { header: c.colStoreOrderNo, cell: (r) => <Button size="sm" variant="ghost" className="font-mono" title={c.viewOrder} onClick={() => openOrder(r.storeOrderNo)}>{r.storeOrderNo}</Button> },
    { header: c.colReceived, numeric: true, cell: (r) => money(r.paidMinor, r.currency) },
    { header: c.colToReturn, numeric: true, cell: (r) => money(r.returnMinor, r.currency) },
    { header: c.colHandled, cell: (r) => <ValueBadge c={c} prefix="abnormal" value={handled(r)} /> },
    { header: c.colReceivedAt, cell: (r) => fmtTime(r.receivedAt) },
    { header: c.detail, stickyEnd: true, cell: (r) => <Button size="sm" variant="outline" onClick={() => setSelected(r)}>{c.detail}</Button> },
  ];

  return <section className="space-y-3">
    <p className="txt-caption text-muted-foreground">{c.abnormalDesc}</p>
    <div className="flex flex-wrap items-end gap-3">
      <label>{c.status}<Select value={status} onChange={(e) => { setStatus(e.target.value as AbnormalPaymentStatus); list.setPage(1); }}>
        {STATUSES.map((s) => <option key={s} value={s}>{labelOf(c, "abnormal", s)}</option>)}
      </Select></label>
      <label>{c.abnormalKeyword}<Input value={list.keyword} maxLength={100} title={c.localFilterHint} onChange={(e) => list.setKeyword(e.target.value)} /></label>
    </div>
    {(q.data?.length ?? 0) >= STORE_PAYMENT_LIST_LIMIT && <Notice tone="warning">{fill(c.capped, { n: STORE_PAYMENT_LIST_LIMIT })}</Notice>}
    <DataTable columns={cols} rows={list.records} loading={q.isPending} error={q.error} onRetry={() => q.refetch()}
      rowKey={(r) => r.payOrderNo} empty={c.empty} />
    <Pagination page={list.page} size={list.size} onSize={list.setSize} total={list.total} onPage={list.setPage} />
    <Drawer open={!!selected} onOpenChange={(open) => { if (!open) setSelected(null); }} title={c.abnormalDetailTitle} desc={selected?.payOrderNo} width="w-[560px]">
      {selected && <>
        <FieldGrid>
          <Field className="mb-3" label={c.colReason}><ValueBadge c={c} prefix="reason" value={selected.reason} /></Field>
          <Field className="mb-3" label={c.colHandled}><ValueBadge c={c} prefix="abnormal" value={handled(selected)} /></Field>
        </FieldGrid>
        <Field label={c.fReasonHelp}>{labelOf(c, "reasonHelp", selected.reason)}</Field>
        <FieldGrid>
          <Field className="mb-3" label={c.colReceived}>{money(selected.paidMinor, selected.currency)}</Field>
          <Field className="mb-3" label={c.colToReturn}>{money(selected.returnMinor, selected.currency)}</Field>
          <Field className="mb-3" label={c.merchantNo}>{selected.merchantNo}</Field>
          <Field className="mb-3" label={c.colStore}>{selected.storeNo}</Field>
          <Field className="mb-3" label={c.colStoreOrderNo}><IdCell value={selected.storeOrderNo} /></Field>
          <Field className="mb-3" label={c.colPayOrderNo}><IdCell value={selected.payOrderNo} /></Field>
          <Field className="mb-3" label={c.cChannel}>{channelLabel(c, selected.payChannel)}</Field>
          <Field className="mb-3" label={c.colReceivedAt}>{fmtTime(selected.receivedAt)}</Field>
          <Field className="mb-3" label={c.fRefundNo}>{selected.refundNo ? <IdCell value={selected.refundNo} /> : c.none}</Field>
          <Field className="mb-3" label={c.fReturnedAt}>{selected.returnedAt ? fmtTime(selected.returnedAt) : "—"}</Field>
          <Field className="mb-3" label={c.fReturnedBy}>{selected.returnedBy ?? c.none}</Field>
        </FieldGrid>
        <DrawerFooter><Button variant="outline" onClick={() => openOrder(selected.storeOrderNo)}>{c.viewOrder}</Button></DrawerFooter>
      </>}
    </Drawer>
    <StoreOrderDetailDrawer c={c} storeOrderNo={orderNo} onClose={() => setOrderNo(null)} />
  </section>;
}
