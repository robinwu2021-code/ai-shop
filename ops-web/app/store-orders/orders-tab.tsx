"use client";

// 门店订单列表：筛选都交给后端，游标翻页（接口不给总数）。
import { useState, type FormEvent } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type { StoreOrderKind, StoreOrderOpsRow, StoreOrderPayState, StoreOrderQ } from "@/lib/api/contracts/store-order";
import { fill } from "@/lib/use-copy";
import { fmtTime, money } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Input, Select } from "@/components/ui/input";
import { HelpNote } from "@/components/ui/help-note";
import { DataTable, type Column } from "@/components/ui/data-table";
import { IdCell } from "@/components/ui/misc";
import { labelOf, labelsOf, valuesOf, type StoreOrdersCopy } from "./copy";
import { ValueBadge } from "./kit";
import { StoreOrderDetailDrawer } from "./order-detail";

const SIZE = 20;

export function OrdersTab({ c }: { c: StoreOrdersCopy }) {
  const [filter, setFilter] = useState<StoreOrderQ>({});
  const [cursors, setCursors] = useState<string[]>([]);
  const [formKey, setFormKey] = useState(0);
  const [opened, setOpened] = useState<string | null>(null);
  const cursor = cursors.at(-1);
  const q = useQuery({
    queryKey: ["store-orders", filter, cursor ?? ""],
    queryFn: () => api.listStoreOrders({ ...filter, cursor, size: SIZE }),
  });

  function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const f = new FormData(e.currentTarget), v = (k: string) => String(f.get(k) ?? "").trim() || undefined;
    setFilter({
      merchantNo: v("merchantNo"), storeNo: v("storeNo"), payState: v("payState") as StoreOrderPayState | undefined,
      orderKind: v("orderKind") as StoreOrderKind | undefined, entry: v("entry"), keyword: v("keyword"), from: v("from"), to: v("to"),
    });
    setCursors([]);
  }
  function reset() {
    setFilter({});
    setCursors([]);
    setFormKey((n) => n + 1);
  }

  const cols: Column<StoreOrderOpsRow>[] = [
    { header: c.colStoreOrderNo, cell: (r) => <IdCell value={r.order.storeOrderNo} /> },
    { header: c.colMerchant, cell: (r) => <>{r.merchantName ?? c.none}<br /><span className="txt-caption text-muted-foreground">{r.merchantNo}</span></> },
    { header: c.colStore, cell: (r) => r.order.storeNo },
    { header: c.orderKind, cell: (r) => labelOf(c, "orderKind", r.order.orderKind) },
    { header: c.colItems, cell: (r) => !r.order.itemSummary ? c.none
      : r.order.itemCount > 1 ? fill(c.itemsN, { first: r.order.itemSummary, n: r.order.itemCount }) : r.order.itemSummary },
    { header: c.payState, cell: (r) => <>
      <ValueBadge c={c} prefix="payState" value={r.order.payState} />
      {r.order.collectState && <><br /><span className="txt-caption text-muted-foreground">{r.order.collectState === "COLLECTING" ? c.collecting : c.collectToConfirm}</span></>}
      {r.order.refundState && <><br /><span className="txt-caption text-warning-ink">{labelOf(c, "refundState", r.order.refundState)}</span></>}
    </> },
    { header: c.colPayable, numeric: true, cell: (r) => money(r.order.payAmount, r.order.currency) },
    { header: c.colRefunded, numeric: true, cell: (r) => <>{r.order.refundedMinor ? money(r.order.refundedMinor, r.order.currency) : c.none}
      {r.order.refundedItemCount > 0 && <><br /><span className="txt-caption text-muted-foreground">{fill(c.refundedItems, { n: r.order.refundedItemCount })}</span></>}</> },
    { header: c.paymentMethods, cell: (r) => labelsOf(c, r.order.paymentMethods.map((m) => ["method", m])) },
    { header: c.entry, cell: (r) => labelOf(c, "entry", r.order.entry) },
    { header: c.colCheckoutAt, cell: (r) => fmtTime(r.order.checkoutAt ?? r.order.paidAt) },
    { header: c.colCreatedAt, cell: (r) => fmtTime(r.order.createdAt) },
    { header: c.detail, stickyEnd: true, cell: (r) => <Button size="sm" variant="outline" onClick={() => setOpened(r.order.storeOrderNo)}>{c.detail}</Button> },
  ];

  return <section className="space-y-3">
    <p className="txt-caption text-muted-foreground">{c.ordersDesc} {c.readonly}</p>
    <HelpNote>{c.ordersHelp}</HelpNote>
    <form key={formKey} className="flex flex-wrap items-end gap-3" onSubmit={submit}>
      <label>{c.merchantNo}<Input name="merchantNo" maxLength={64} /></label>
      <label>{c.storeNo}<Input name="storeNo" maxLength={64} /></label>
      <label>{c.payState}<Select name="payState" defaultValue="">
        <option value="">{c.all}</option>
        {valuesOf(c, "payState").map((s) => <option key={s} value={s}>{labelOf(c, "payState", s)}</option>)}
      </Select></label>
      <label>{c.orderKind}<Select name="orderKind" defaultValue="">
        <option value="">{c.all}</option>
        {valuesOf(c, "orderKind").map((s) => <option key={s} value={s}>{labelOf(c, "orderKind", s)}</option>)}
      </Select></label>
      <label>{c.entry}<Select name="entry" defaultValue="">
        <option value="">{c.all}</option>
        {valuesOf(c, "entry").map((s) => <option key={s} value={s}>{labelOf(c, "entry", s)}</option>)}
      </Select></label>
      <label>{c.keyword}<Input name="keyword" maxLength={100} pattern="[A-Za-z0-9_.:\-]*" placeholder={c.keywordPlaceholder} /></label>
      <label>{c.from}<Input name="from" type="date" /></label>
      <label>{c.to}<Input name="to" type="date" /></label>
      <Button type="submit" disabled={q.isFetching}>{c.search}</Button>
      <Button type="button" variant="outline" onClick={reset}>{c.reset}</Button>
    </form>
    <DataTable columns={cols} rows={q.data?.items} loading={q.isPending} error={q.error} onRetry={() => q.refetch()}
      rowKey={(r) => r.order.storeOrderNo} empty={c.empty} />
    <div className="flex justify-end gap-2">
      <Button variant="outline" disabled={!cursors.length || q.isFetching} onClick={() => setCursors((v) => v.slice(0, -1))}>{c.previous}</Button>
      <Button variant="outline" disabled={!q.data?.nextCursor || q.isFetching} onClick={() => setCursors((v) => [...v, q.data!.nextCursor!])}>{c.next}</Button>
    </div>
    <StoreOrderDetailDrawer c={c} storeOrderNo={opened} onClose={() => setOpened(null)} />
  </section>;
}
