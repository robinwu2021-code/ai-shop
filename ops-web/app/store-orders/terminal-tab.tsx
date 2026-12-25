"use client";

// 终端收款：终端刷卡收到了钱、但核对不过没记进订单的那些。接口只按状态给最近的一批，门店与单号在这一批里筛。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { STORE_PAYMENT_LIST_LIMIT, type TerminalExceptionStatus, type TerminalPaymentException } from "@/lib/api/contracts/store-order";
import { fill } from "@/lib/use-copy";
import { fmtTime, money } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Input, Select } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Drawer, DrawerFooter, Field, FieldGrid } from "@/components/ui/drawer";
import { IdCell, Pagination } from "@/components/ui/misc";
import { labelOf, type StoreOrdersCopy } from "./copy";
import { ValueBadge, useLocalList } from "./kit";
import { StoreOrderDetailDrawer } from "./order-detail";

const STATUSES: readonly TerminalExceptionStatus[] = ["EXCEPTION", "RETURNED"];

export function TerminalTab({ c }: { c: StoreOrdersCopy }) {
  const [status, setStatus] = useState<TerminalExceptionStatus>("EXCEPTION");
  const [selected, setSelected] = useState<TerminalPaymentException | null>(null);
  const [orderNo, setOrderNo] = useState<string | null>(null);
  const q = useQuery({ queryKey: ["terminal-payment-exceptions", status], queryFn: () => api.listTerminalPaymentExceptions(status) });
  const list = useLocalList(q.data, (r) => [r.storeNo, r.entityNo, r.storeOrderNo, r.payOrderNo, r.attemptNo, r.terminalNo]);
  const openOrder = (no: string) => { setSelected(null); setOrderNo(no); };
  const card = (r: TerminalPaymentException) => r.cardLast4 ? `${r.cardBrand ?? ""} ···· ${r.cardLast4}`.trim() : c.none;

  const cols: Column<TerminalPaymentException>[] = [
    { header: c.colAttemptNo, cell: (r) => <IdCell value={r.attemptNo} /> },
    { header: c.colStore, cell: (r) => <>{r.storeNo}<br /><span className="txt-caption text-muted-foreground">{r.entityNo}</span></> },
    { header: c.colStoreOrderNo, cell: (r) => <Button size="sm" variant="ghost" className="font-mono" title={c.viewOrder} onClick={() => openOrder(r.storeOrderNo)}>{r.storeOrderNo}</Button> },
    { header: c.colPayOrderNo, cell: (r) => r.payOrderNo ? <IdCell value={r.payOrderNo} /> : c.none },
    { header: c.colTerminal, cell: (r) => r.terminalNo ?? c.none },
    { header: c.colPaid, numeric: true, cell: (r) => money(r.paidMinor, r.currency) },
    { header: c.colCard, cell: card },
    { header: c.status, cell: (r) => <ValueBadge c={c} prefix="terminal" value={r.status} /> },
    { header: c.colReturn, cell: (r) => r.returnStatus ? <ValueBadge c={c} prefix="return" value={r.returnStatus} /> : c.noReturnYet },
    { header: c.colPaidAt, cell: (r) => fmtTime(r.paidAt) },
    { header: c.detail, stickyEnd: true, cell: (r) => <Button size="sm" variant="outline" onClick={() => setSelected(r)}>{c.detail}</Button> },
  ];

  return <section className="space-y-3">
    <p className="txt-caption text-muted-foreground">{c.terminalDesc} {c.readonly}</p>
    <div className="flex flex-wrap items-end gap-3">
      <label>{c.status}<Select value={status} onChange={(e) => { setStatus(e.target.value as TerminalExceptionStatus); list.setPage(1); }}>
        {STATUSES.map((s) => <option key={s} value={s}>{labelOf(c, "terminal", s)}</option>)}
      </Select></label>
      <label>{c.terminalKeyword}<Input value={list.keyword} maxLength={100} title={c.localFilterHint} onChange={(e) => list.setKeyword(e.target.value)} /></label>
    </div>
    {(q.data?.length ?? 0) >= STORE_PAYMENT_LIST_LIMIT && <Notice tone="warning">{fill(c.capped, { n: STORE_PAYMENT_LIST_LIMIT })}</Notice>}
    <DataTable columns={cols} rows={list.records} loading={q.isPending} error={q.error} onRetry={() => q.refetch()}
      rowKey={(r) => r.attemptNo} empty={c.empty} />
    <Pagination page={list.page} size={list.size} onSize={list.setSize} total={list.total} onPage={list.setPage} />
    <Drawer open={!!selected} onOpenChange={(open) => { if (!open) setSelected(null); }} title={c.terminalDetailTitle} desc={selected?.attemptNo} width="w-[560px]">
      {selected && <>
        <FieldGrid>
          <Field className="mb-3" label={c.status}><ValueBadge c={c} prefix="terminal" value={selected.status} /></Field>
          <Field className="mb-3" label={c.colPaid}>{money(selected.paidMinor, selected.currency)}</Field>
          <Field className="mb-3" label={c.fFailCode}>{selected.failCode ?? c.none}</Field>
          <Field className="mb-3" label={c.colCard}>{card(selected)}</Field>
          <Field className="mb-3" label={c.fEntity}>{selected.entityNo}</Field>
          <Field className="mb-3" label={c.colStore}>{selected.storeNo}</Field>
          <Field className="mb-3" label={c.colStoreOrderNo}><IdCell value={selected.storeOrderNo} /></Field>
          <Field className="mb-3" label={c.colPayOrderNo}>{selected.payOrderNo ? <IdCell value={selected.payOrderNo} /> : c.none}</Field>
          <Field className="mb-3" label={c.colTerminal}>{selected.terminalNo ?? c.none}</Field>
          <Field className="mb-3" label={c.colPaidAt}>{fmtTime(selected.paidAt)}</Field>
          <Field className="mb-3" label={c.fSettledAt}>{fmtTime(selected.settledAt)}</Field>
          <Field className="mb-3" label={c.fReturnStatus}>{selected.returnStatus ? <ValueBadge c={c} prefix="return" value={selected.returnStatus} /> : c.noReturnYet}</Field>
          <Field className="mb-3" label={c.fReturnAttemptNo}>{selected.returnAttemptNo ? <IdCell value={selected.returnAttemptNo} /> : c.none}</Field>
        </FieldGrid>
        <DrawerFooter><Button variant="outline" onClick={() => openOrder(selected.storeOrderNo)}>{c.viewOrder}</Button></DrawerFooter>
      </>}
    </Drawer>
    <StoreOrderDetailDrawer c={c} storeOrderNo={orderNo} onClose={() => setOrderNo(null)} />
  </section>;
}
