"use client";

// 门店订单详情抽屉：订单、商品、服务交付、每次收款尝试、收款流水、异常收款、退款、状态记录。只读。
// 终端收款、异常收款两页点门店订单号也开它（抽屉不叠层：那两页先关自己的详情再开这个）。
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type {
  StoreOrderAttempt, StoreOrderDelivery, StoreOrderDetail, StoreOrderEvent, StoreOrderItem, StoreOrderPayment,
  StoreOrderPaymentException, StoreOrderRefund,
} from "@/lib/api/contracts/store-order";
import { fill } from "@/lib/use-copy";
import { fmtTime, money } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { IdCell, Skeleton } from "@/components/ui/misc";
import { cardText, channelLabel, joined, labelOf, labelsOf, logStatusLabel, logText, type StoreOrdersCopy } from "./copy";
import { ValueBadge } from "./kit";

export function StoreOrderDetailDrawer({ c, storeOrderNo, onClose }: {
  c: StoreOrdersCopy; storeOrderNo: string | null; onClose: () => void;
}) {
  const q = useQuery({
    queryKey: ["store-order", storeOrderNo],
    queryFn: () => api.getStoreOrder(storeOrderNo!),
    enabled: !!storeOrderNo,
  });
  return <Drawer open={!!storeOrderNo} onOpenChange={(open) => { if (!open) onClose(); }} title={c.detailTitle}
    desc={storeOrderNo ?? undefined} width="w-[880px]">
    {q.isPending && <Skeleton className="h-40 w-full" />}
    {q.error && <p role="alert">{c.detailLoadFailed}: {q.error instanceof Error ? q.error.message : String(q.error)}{" "}
      <Button size="sm" variant="outline" onClick={() => q.refetch()}>{c.retry}</Button></p>}
    {q.data && <Detail c={c} d={q.data} error={q.error ?? undefined} onRetry={() => q.refetch()} />}
  </Drawer>;
}

function Detail({ c, d, error, onRetry }: { c: StoreOrdersCopy; d: StoreOrderDetail; error?: unknown; onRetry: () => void }) {
  const o = d.order.order, cur = o.currency;
  const text = (v?: string | null) => v || c.none;
  const items: Column<StoreOrderItem>[] = [
    { header: c.cTitle, cell: (r) => r.title },
    { header: c.cSku, cell: (r) => text(r.skuNo) },
    { header: c.cQty, numeric: true, cell: (r) => r.qty },
    { header: c.cPrice, numeric: true, cell: (r) => money(r.price, cur) },
    { header: c.cAmount, numeric: true, cell: (r) => money(r.amount, cur) },
    { header: c.cRefundedQty, numeric: true, cell: (r) => r.refundedQty || c.none },
    { header: c.colRefunded, numeric: true, cell: (r) => r.refundedMinor ? money(r.refundedMinor, cur) : c.none },
  ];
  const deliveries: Column<StoreOrderDelivery>[] = [
    { header: c.cTitle, cell: (r) => r.title },
    { header: c.cSpec, cell: (r) => text(r.spec) },
    { header: c.cProgress, numeric: true, cell: (r) => `${r.doneQty} / ${r.dueQty}` },
    { header: c.cUnits, cell: (r) => !r.units.length ? c.none : r.units.map((u) => <div key={u.unitNo}>
      {fill(c.unitN, { n: u.ordinal })} <ValueBadge c={c} prefix="unitState" value={u.state} />
      <span className="txt-caption text-muted-foreground"> {[u.finishedAt && fmtTime(u.finishedAt), u.workOrderNo].filter(Boolean).join(" · ")}</span>
    </div>) },
  ];
  const attempts: Column<StoreOrderAttempt>[] = [
    { header: c.cAttemptNo, cell: (r) => <IdCell value={r.attemptNo} /> },
    { header: c.entry, cell: (r) => labelOf(c, "entry", r.entry) },
    { header: c.cStatus, cell: (r) => <><ValueBadge c={c} prefix="attempt" value={r.status} />
      {r.failCode && <><br /><span className="txt-caption text-destructive">{labelOf(c, "fail", r.failCode)}</span></>}</> },
    { header: c.cAmount, numeric: true, cell: (r) => money(r.amountMinor, r.currency) },
    { header: c.cPaid, numeric: true, cell: (r) => r.paidMinor == null ? c.none : money(r.paidMinor, r.currency) },
    { header: c.colRefunded, numeric: true, cell: (r) => r.refundedMinor ? money(r.refundedMinor, r.currency) : c.none },
    { header: c.cPayOrderNo, cell: (r) => r.payOrderNo ? <IdCell value={r.payOrderNo} /> : c.none },
    { header: c.cTerminal, cell: (r) => <>{text(r.terminalNo)}
      {r.cardLast4 && <><br /><span className="txt-caption text-muted-foreground">{cardText(c, r.cardBrand, r.cardLast4)}</span></>}</> },
    { header: c.cChannel, cell: (r) => joined(c, [r.payChannel && channelLabel(c, r.payChannel), r.paymentMethod && labelOf(c, "method", r.paymentMethod)]) },
    { header: c.cTime, cell: (r) => fmtTime(r.paidAt ?? r.createdAt) },
  ];
  const payments: Column<StoreOrderPayment>[] = [
    { header: c.cRecordNo, cell: (r) => <IdCell value={r.recordNo} /> },
    { header: c.cPurpose, cell: (r) => labelsOf(c, [["purpose", r.purpose], ["source", r.source]]) },
    { header: c.cMethod, cell: (r) => labelsOf(c, [["method", r.method], ["entry", r.entry]]) },
    { header: c.cAmount, numeric: true, cell: (r) => <span className={r.amountMinor < 0 ? "text-destructive" : ""}>{money(r.amountMinor, r.currency)}</span> },
    { header: c.cStatus, cell: (r) => labelOf(c, "paymentStatus", r.status) },
    { header: c.cException, cell: (r) => r.exceptionReason ? <ValueBadge c={c} prefix="reason" value={r.exceptionReason} /> : c.none },
    { header: c.cPayOrderNo, cell: (r) => r.payOrderNo ? <IdCell value={r.payOrderNo} /> : c.none },
    { header: c.cRefundNo, cell: (r) => r.refundNo ? <IdCell value={r.refundNo} /> : c.none },
    { header: c.cRecordedBy, cell: (r) => text(r.recordedBy) },
    { header: c.cTime, cell: (r) => fmtTime(r.receivedAt) },
  ];
  const exceptions: Column<StoreOrderPaymentException>[] = [
    { header: c.colReason, cell: (r) => labelOf(c, "notice", r.reason) },
    { header: c.cAmount, numeric: true, cell: (r) => money(r.amountMinor, r.currency) },
    { header: c.cResult, cell: (r) => <ValueBadge c={c} prefix="noticeResult" value={r.result ?? "PENDING"} /> },
    { header: c.cRefundNo, cell: (r) => r.refundNo ? <IdCell value={r.refundNo} /> : c.none },
    { header: c.cDetectedAt, cell: (r) => fmtTime(r.detectedAt) },
    { header: c.cClosedAt, cell: (r) => r.closedAt ? fmtTime(r.closedAt) : c.none },
  ];
  const refunds: Column<StoreOrderRefund>[] = [
    { header: c.cRefundNo, cell: (r) => <IdCell value={r.refundNo ?? r.no} /> },
    { header: c.cKind, cell: (r) => labelOf(c, "refundKind", r.kind) },
    { header: c.cStatus, cell: (r) => <><ValueBadge c={c} prefix="return" value={r.status} />
      {r.failCode && <><br /><span className="txt-caption text-destructive">{labelOf(c, "fail", r.failCode)}</span></>}</> },
    { header: c.cAmount, numeric: true, cell: (r) => money(r.amountMinor, r.currency) },
    { header: c.cReason, cell: (r) => text(r.reason) },
    { header: c.fOperator, cell: (r) => text(r.operatorNo) },
    { header: c.cApprover, cell: (r) => text(r.approverNo) },
    { header: c.cTime, cell: (r) => fmtTime(r.settledAt ?? r.createdAt) },
  ];
  const timeline: Column<StoreOrderEvent>[] = [
    { header: c.cTime, cell: (r) => fmtTime(r.at) },
    { header: c.cEvent, cell: (r) => {
      const text = logText(c, r);
      if (!r.event) return text || c.none;
      const event = labelOf(c, "event", r.event);
      return <>{event}{text && text !== event && <><br /><span className="txt-caption text-muted-foreground">{text}</span></>}</>;
    } },
    { header: c.cFromTo, cell: (r) => [r.fromStatus, r.status].filter((v) => !!v).map((v) => logStatusLabel(c, r.event, v!)).join(" → ") || c.none },
    { header: c.fOperator, cell: (r) => joined(c, [r.operatorType && labelOf(c, "operatorType", r.operatorType), r.operatorNo]) },
  ];
  return <>
    <DrawerSection title={c.secBasic} first>
      <FieldGrid className="grid-cols-3">
        <Field className="mb-3" label={c.colStoreOrderNo}><IdCell value={o.storeOrderNo} /></Field>
        <Field className="mb-3" label={c.fOrderNo}><IdCell value={o.orderNo} /></Field>
        <Field className="mb-3" label={c.fPayGroupNo}>{text(o.payGroupNo)}</Field>
        <Field className="mb-3" label={c.colMerchant}>{d.order.merchantName ?? c.none} <span className="txt-caption text-muted-foreground">{d.order.merchantNo}</span></Field>
        <Field className="mb-3" label={c.colStore}>{o.storeNo}</Field>
        <Field className="mb-3" label={c.orderKind}>{labelOf(c, "orderKind", o.orderKind)}</Field>
        <Field className="mb-3" label={c.payState}><ValueBadge c={c} prefix="payState" value={o.payState} /></Field>
        <Field className="mb-3" label={c.fStatus}>{labelOf(c, "orderStatus", o.status)}</Field>
        <Field className="mb-3" label={c.entry}>{labelOf(c, "entry", o.entry)}</Field>
        <Field className="mb-3" label={c.colPayable}>{money(o.payAmount, cur)}</Field>
        <Field className="mb-3" label={c.colRefunded}>{o.refundedMinor ? money(o.refundedMinor, cur) : c.none}
          {o.refundedItemCount > 0 && <span className="txt-caption text-muted-foreground"> {fill(c.refundedItems, { n: o.refundedItemCount })}</span>}</Field>
        <Field className="mb-3" label={c.paymentMethods}>{labelsOf(c, o.paymentMethods.map((m) => ["method", m]))}</Field>
        <Field className="mb-3" label={c.fCard}>{text(o.cardLast4)}</Field>
        <Field className="mb-3" label={c.colCreatedAt}>{fmtTime(o.createdAt)}</Field>
        <Field className="mb-3" label={c.colCheckoutAt}>{fmtTime(o.checkoutAt)}</Field>
        <Field className="mb-3" label={c.fPaidAt}>{fmtTime(o.paidAt)}</Field>
        <Field className="mb-3" label={c.fCaller}>{labelOf(c, "caller", o.caller)}</Field>
        <Field className="mb-3" label={c.fFulfillment}>{labelOf(c, "fulfillment", o.fulfillment)}</Field>
        <Field className="mb-3" label={c.fOperator}>{text(o.operatorNo)}</Field>
      </FieldGrid>
      {o.remark && <Field label={c.fRemark}>{o.remark}</Field>}
    </DrawerSection>
    <DrawerSection title={c.secItems}>
      <DataTable compact error={error} onRetry={onRetry} columns={items} rows={d.items} rowKey={(r) => r.lineNo} empty={c.noItems} />
    </DrawerSection>
    <DrawerSection title={c.secDeliveries} desc={c.secDeliveriesDesc}>
      <DataTable compact error={error} onRetry={onRetry} columns={deliveries} rows={d.deliveries} rowKey={(r) => r.orderLineNo} empty={c.noDeliveries} />
    </DrawerSection>
    <DrawerSection title={c.secAttempts}>
      <DataTable compact error={error} onRetry={onRetry} columns={attempts} rows={d.attempts} rowKey={(r) => r.attemptNo} empty={c.noAttempts} />
    </DrawerSection>
    <DrawerSection title={c.secPayments} desc={c.secPaymentsDesc}>
      <DataTable compact error={error} onRetry={onRetry} columns={payments} rows={d.payments} rowKey={(r) => r.recordNo} empty={c.noPayments} />
    </DrawerSection>
    <DrawerSection title={c.secExceptions} desc={c.secExceptionsDesc}>
      <DataTable compact error={error} onRetry={onRetry} columns={exceptions} rows={d.paymentExceptions} rowKey={(r) => `${r.detectedAt}:${r.reason}:${r.amountMinor}`} empty={c.noExceptions} />
    </DrawerSection>
    <DrawerSection title={c.secRefunds}>
      <DataTable compact error={error} onRetry={onRetry} columns={refunds} rows={d.refunds} rowKey={(r) => r.no} empty={c.noRefunds} />
    </DrawerSection>
    <DrawerSection title={c.secTimeline}>
      <DataTable compact error={error} onRetry={onRetry} columns={timeline} rows={d.timeline} rowKey={(r) => `${r.at}:${r.event}:${r.status}`} empty={c.noTimeline} />
    </DrawerSection>
  </>;
}
