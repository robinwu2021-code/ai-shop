"use client";

// 商城订单详情抽屉：三维状态 · 冻结报价 · 付款尝试 · 发货 · 退款审核 · 线下核款。
//
// 订单页、待审队列、代客下单三处共用这一个抽屉 —— 同一张单在三个地方长得不一样，
// 运营会以为是三张单。
//
// 线下面板把**三类状态分开**：申报（买家说付了）、资金（平台确认到账没有）、权益（门店能不能用）。
// 抽屉只看；发货、批准退款、录入出款、核款、补充资料各是一个弹窗（*-dialogs.tsx）。
// 核款回 ACCEPTED 只表示受理：资金端还没确认，恢复任务会继续推进，界面不能写「已到账」。
import * as React from "react";
import { CashRefundsSection } from "@/components/offline/cash-refunds";
import { useFinancialLock } from "@/components/offline/financial-lock";
import { usePendingKey } from "@/lib/pending-command";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { isApiError } from "@/lib/api/error";
import { describeError } from "@/lib/commerce-reason";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import type {
  MallOfflineActionView, MallOfflineClaimView, MallOrderDetailView, MallPaymentAttempt, MallQuoteComponent, MallRefundReviewQuoteView,
  MallRefundView, MallShipment,
} from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { StatusBadge } from "@/components/ui/status-badge";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { OfflineConfirmDialog, OfflineReviewRecovery, SupplementDialog, useOfflineReview } from "./offline-dialogs";
import { ClaimReceipts } from "./order-evidence";
import { OfflineReviewLock, useDrawerLock, useRefreshOrder } from "./order-refresh";
import { RefundApproveDialog, RefundPayoutDialog } from "./refund-dialogs";
import {
  ActionResult, Money, OrderAxes, asyncMap, claimMap, fmtAt, fulfillmentMap, newOpNo, paymentMap, showErr, type MallCopy,
} from "./shared";

/** 子表的数据都来自同一个订单查询：错误态与重试也跟着它走 */
interface Src { error: unknown; onRetry: () => void }

export function OrderDrawer({ c, storeNo, orderNo, onClose }: { c: MallCopy; storeNo: string; orderNo: string | null; onClose: () => void }) {
  const q = useQuery({ queryKey: ["mall-order", storeNo, orderNo], queryFn: () => api.mallOrder(storeNo, orderNo!), enabled: !!orderNo });
  const d = q.data;
  const [reviewPending, setReviewPending] = React.useState(false);
  const bodyKey = usePendingKey("mall-order-body", storeNo, orderNo ?? "");
  return (
    <Drawer open={!!orderNo} onOpenChange={(o) => !o && !reviewPending && onClose()} width="w-[760px]"
      title={orderNo ? fill(c.orderTitle, { no: orderNo }) : ""} desc={fill(c.orderStoreDesc, { store: storeNo })}>
      <OfflineReviewLock.Provider value={setReviewPending}>
      {q.error && !d ? (
        <DataTable columns={[]} rows={undefined} error={showErr(q.error)} onRetry={() => q.refetch()} rowKey={() => ""} empty={c.ordersEmpty} />
      ) : q.isLoading || !d ? <p className="txt-caption text-muted-foreground">{c.loading}</p> : (
        <OrderBody key={bodyKey} c={c} storeNo={storeNo} d={d} src={{ error: showErr(q.error), onRetry: () => q.refetch() }} />
      )}
      </OfflineReviewLock.Provider>
    </Drawer>
  );
}

function OrderBody({ c, storeNo, d, src }: { c: MallCopy; storeNo: string; d: MallOrderDetailView; src: Src }) {
  const o = d.summary?.order;
  const compColumns: Column<MallQuoteComponent>[] = [
    { header: c.colComponent, cell: (x) => <code className="txt-caption">{x.componentNo}</code> },
    { header: c.colKind, cell: (x) => x.kind },
    { header: c.colQty, numeric: true, cell: (x) => x.quantity },
    { header: c.colCycle, numeric: true, cell: (x) => (x.cycleDays ? fill(c.daysN, { n: x.cycleDays }) : "—") },
    { header: c.colDeal, numeric: true, cell: (x) => <Money m={x.dealAmount} /> },
    { header: c.colCredit, numeric: true, cell: (x) => <Money m={x.creditAmount} /> },
    { header: c.colCash, numeric: true, cell: (x) => <Money m={x.cashAmount} /> },
  ];
  const attemptColumns: Column<MallPaymentAttempt>[] = [
    { header: c.colChannel, cell: (x) => `${x.channel} / ${x.payMethod}` },
    { header: c.colAmount, numeric: true, cell: (x) => <Money m={x.amount} /> },
    { header: c.colStatus, cell: (x) => <StatusBadge map={asyncMap(c)} value={x.status ?? "PENDING"} /> },
    { header: c.colPaymentNo, cell: (x) => x.paymentNo ? <code className="txt-caption">{x.paymentNo}</code> : "—" },
    { header: c.colPaidAt, cell: (x) => fmtAt(x.paidAt) },
    { header: c.colNote, cell: (x) => x.errorCode === "MALL_UNMATCHED"
      ? <Badge tone="danger">{c.unmatchedBadge}</Badge> : x.errorCode ? <code className="txt-caption">{x.errorCode}</code> : "—" },
  ];
  return (
    <div className="space-y-2">
      <FieldGrid>
        <Field label={c.colOrderStatus}><Badge tone="outline">{o?.status}</Badge></Field>
        <Field label={c.colPayable}><Money m={o?.payable} /></Field>
        <Field label={c.colCreatedAt}>{fmtAt(o?.createdAt)}</Field>
        <Field label={c.colQuoteNo}><code className="txt-caption">{d.quote?.quoteNo}</code></Field>
      </FieldGrid>
      <Field label={c.axesLabel}><OrderAxes c={c} s={d.summary} /></Field>
      <Notice tone="muted">{c.axesNotice}</Notice>
      <RecoverBar c={c} storeNo={storeNo} d={d} />

      <DrawerSection title={c.secQuote} desc={c.secQuoteDesc}>
        <DataTable columns={compColumns} rows={d.quote?.components ?? o?.components} error={src.error} onRetry={src.onRetry} rowKey={(x) => x.componentNo ?? ""} empty={c.componentsEmpty} />
      </DrawerSection>
      <DrawerSection title={c.secAttempts} desc={c.secAttemptsDesc}>
        <DataTable columns={attemptColumns} rows={d.paymentAttempts} error={src.error} onRetry={src.onRetry} rowKey={(x) => x.attemptNo ?? ""} empty={c.attemptsEmpty} />
      </DrawerSection>
      <OfflinePanel c={c} storeNo={storeNo} d={d} />
      <ShipmentsSection c={c} storeNo={storeNo} d={d} src={src} />
      <RefundsSection c={c} storeNo={storeNo} d={d} src={src} />
    </div>
  );
}

// ── 重试履约 ──────────────────────────────────────────────────────────

/** 生产暂无恢复 worker：停在待付款 / 履约中的单由运营手动重跑一次（后端幂等）。 */
function RecoverBar({ c, storeNo, d }: { c: MallCopy; storeNo: string; d: MallOrderDetailView }) {
  const orderNo = d.summary!.order!.orderNo!;
  const refresh = useRefreshOrder(storeNo, orderNo);
  const qc = useQueryClient();
  const pay = d.summary?.paymentStatus;
  const ful = d.summary?.fulfillmentStatus;
  const stuck = pay === "PAID" ? ["PENDING", "PROCESSING", "PARTIAL"].includes(ful ?? "") : pay !== "CLOSED";
  const run = useMutation({
    mutationFn: () => api.recoverMallOrder(storeNo, orderNo),
    onSuccess: (detail) => {
      qc.setQueryData(["mall-order", storeNo, orderNo], detail);
      refresh();
      notify.success(c.toastRecovered);
    },
  });
  if (!stuck) return null;
  return (
    <div className="flex items-center justify-between gap-3">
      <p className="txt-caption text-muted-foreground">{c.recoverDesc}</p>
      <Button variant="outline" loading={run.isPending} onClick={() => run.mutate()}>{c.btnRecover}</Button>
    </div>
  );
}

// ── 发货 ──────────────────────────────────────────────────────────────

function ShipmentsSection({ c, storeNo, d, src }: { c: MallCopy; storeNo: string; d: MallOrderDetailView; src: Src }) {
  const allow = useCan();
  const orderNo = d.summary!.order!.orderNo!;
  const refresh = useRefreshOrder(storeNo, orderNo);
  const hardware = d.hardwareItems ?? [];
  const [form, setForm] = React.useState({ componentNo: hardware[0]?.orderComponentNo ?? "", carrierCode: "", trackingNo: "", quantity: "1" });
  const [opNo, setOpNo] = React.useState(() => newOpNo("SHIP"));
  const qc = useQueryClient();
  // Recovery may finish an earlier submission after the initial response was lost.
  React.useEffect(() => {
    if (d.shipments?.some(s => s.requestOperationNo === opNo && s.status === "SUCCEEDED")) {
      setOpNo(newOpNo("SHIP"));
      setForm(f => ({ ...f, trackingNo: "", quantity: "1" }));
    }
  }, [d.shipments, opNo]);
  const [open, setOpen] = React.useState(false);
  const ship = useMutation({
    mutationFn: () => api.shipMallOrder(storeNo, orderNo, { orderComponentNo: form.componentNo, operationNo: opNo,
      carrierCode: form.carrierCode.trim(), trackingNo: form.trackingNo.trim(), quantity: Number(form.quantity) }),
    onSuccess: (detail) => {
      qc.setQueryData(["mall-order", storeNo, orderNo], detail);
      refresh();
      if (detail.shipments?.find(x => x.requestOperationNo === opNo)?.status !== "SUCCEEDED") {
        notify.info(c.shipPending);
        return;
      }
      notify.success(c.toastShipped);
      setOpen(false);
    },
  });
  if (!hardware.length) return null;
  const shipped = (no?: string) => (d.shipments ?? []).filter((s) => s.orderComponentNo === no && s.status === "SUCCEEDED").reduce((a, s) => a + (s.quantity ?? 0), 0);
  const columns: Column<MallShipment>[] = [
    { header: c.colComponent, cell: (x) => <code className="txt-caption">{x.orderComponentNo}</code> },
    { header: c.colCarrier, cell: (x) => x.carrierCode },
    { header: c.colTracking, cell: (x) => x.trackingNo },
    { header: c.colQty, numeric: true, cell: (x) => x.quantity },
    { header: c.colStatus, cell: (x) => <StatusBadge map={asyncMap(c)} value={x.status ?? "PENDING"} /> },
  ];
  const paid = d.summary?.paymentStatus === "PAID";
  const quantity = Number(form.quantity);
  const item = hardware.find(h => h.orderComponentNo === form.componentNo);
  const pending = d.shipments?.find(s => s.orderComponentNo === form.componentNo && s.status !== "SUCCEEDED");
  const valid = item && form.carrierCode.trim() && form.trackingNo.trim() && Number.isSafeInteger(quantity)
    && quantity > 0 && quantity <= item.quantity - shipped(item.orderComponentNo)
    && (!pending || (pending.requestOperationNo === opNo && pending.carrierCode === form.carrierCode.trim()
      && pending.trackingNo === form.trackingNo.trim() && pending.quantity === quantity));
  return (
    <DrawerSection title={c.secShipments} desc={c.secShipmentsDesc}>
      <p className="mb-2 txt-caption text-muted-foreground">
        {hardware.map((h) => fill(c.shippedOf, { no: h.hardwareSkuNo, done: shipped(h.orderComponentNo), total: h.quantity })).join(" · ")}
      </p>
      <DataTable columns={columns} rows={d.shipments} error={src.error} onRetry={src.onRetry} rowKey={(x) => x.operationNo ?? ""} empty={c.shipmentsEmpty} />
      {allow("commerce:mall:shipment:write") && paid && hardware.some(h => shipped(h.orderComponentNo) < h.quantity) && (
        <Button size="sm" variant="outline" className="mt-3" onClick={() => setOpen(true)}>{c.btnNewShipment}</Button>
      )}
      {!paid && <Notice tone="muted" className="mt-2">{c.shipNeedsPaid}</Notice>}
      {/* 表单与操作号留在本区块：结果未明时关掉弹窗再打开，仍是同一次提交，不会发成两单 */}
      <FormDialog open={open} onClose={() => setOpen(false)} title={c.btnNewShipment} desc={orderNo} submitText={c.btnShip}
        disabled={!valid} submitting={ship.isPending} onSubmit={() => ship.mutate()}>
        <div className="space-y-1">
          <Label htmlFor="sh-comp" required>{c.colComponent}</Label>
          <Select id="sh-comp" className="w-full" value={form.componentNo} onChange={(e) => { setOpNo(newOpNo("SHIP")); setForm(f => ({ ...f, componentNo: e.target.value, trackingNo: "", quantity: "1" })); }}>
            {hardware.map((h) => <option key={h.orderComponentNo} value={h.orderComponentNo}>{h.hardwareSkuNo} · {h.orderComponentNo}</option>)}
          </Select>
        </div>
        <div className="space-y-1">
          <Label htmlFor="sh-carrier" required>{c.colCarrier}</Label>
          <Input id="sh-carrier" value={form.carrierCode} onChange={(e) => setForm((f) => ({ ...f, carrierCode: e.target.value }))} />
        </div>
        <div className="space-y-1">
          <Label htmlFor="sh-no" required>{c.colTracking}</Label>
          <Input id="sh-no" value={form.trackingNo} onChange={(e) => setForm((f) => ({ ...f, trackingNo: e.target.value }))} />
        </div>
        <div className="space-y-1">
          <Label htmlFor="sh-qty" required>{c.colQty}</Label>
          <Input id="sh-qty" inputMode="numeric" value={form.quantity} onChange={(e) => setForm((f) => ({ ...f, quantity: e.target.value }))} />
        </div>
      </FormDialog>
    </DrawerSection>
  );
}

// ── 退款 ──────────────────────────────────────────────────────────────

function RefundsSection({ c, storeNo, d, src }: { c: MallCopy; storeNo: string; d: MallOrderDetailView; src: Src }) {
  const allow = useCan();
  const orderNo = d.summary!.order!.orderNo!;
  const refresh = useRefreshOrder(storeNo, orderNo);
  const { confirm, dialog } = useConfirm();
  const [review, setReview] = React.useState<{ refund: MallRefundView; quote: MallRefundReviewQuoteView } | null>(null);
  const [payoutFor, setPayoutFor] = React.useState<MallRefundView | null>(null);
  const offline = (d.paymentAttempts ?? []).some((a) => a.channel === "OFFLINE");

  const quote = useMutation({
    mutationFn: (r: MallRefundView) => api.reviewMallRefund(storeNo, orderNo, r.refundNo!, { requestDigest: r.requestDigest!, reviewQuoteNo: null }),
    onSuccess: (qv, r) => setReview({ refund: r, quote: qv }),
  });
  const reject = (r: MallRefundView) => confirm({
    title: c.refundRejectTitle, desc: c.refundRejectDesc, requireReason: true, danger: true,
    action: (reason) => api.rejectMallRefund(storeNo, orderNo, r.refundNo!, { requestDigest: r.requestDigest!, reviewEvidence: reason })
      .then(() => { refresh(); notify.success(c.toastRefundRejected); }),
  });

  const receiptDocs=useQuery({queryKey:["mall-offline",storeNo,orderNo,"documentation"],queryFn:()=>api.offlineReceiptDocumentation(storeNo,orderNo),enabled:offline,retry:false});
  if(receiptDocs.data?.confirmations.some(x=>x.testPayment))return <Notice tone="warning">{c.testNoCashRefund}</Notice>;
  if (!d.refunds?.length) return null;
  const canReview = allow("commerce:refund:review");
  const columns: Column<MallRefundView>[] = [
    { header: c.colRefundNo, cell: (x) => <code className="txt-caption">{x.refundNo}</code> },
    { header: c.colComponent, cell: x => {
      if (x.hardware) {
        const { orderComponentNo, quantity } = x.hardware;
        const shipped = (d.shipments ?? []).filter(s => s.orderComponentNo === orderComponentNo && s.status === "SUCCEEDED")
          .reduce((n, s) => n + (s.quantity ?? 0), 0);
        return <span>{orderComponentNo} · {fill(c.refundUnits, { quantity, shipped })}</span>;
      }
      return x.sourcePeriodNos?.map(no => <div key={no}>{no} · {d.deliveredSources?.find(s => s.periodNo === no)?.entitlementCodes.join(", ")}</div>);
    } },
    { header: c.colReview, cell: (x) => <Badge tone={x.reviewStatus === "APPROVED" ? "success" : x.reviewStatus === "DECLINED" ? "muted" : "warning"}>{x.reviewStatus ?? "—"}</Badge> },
    { header: c.colFunds, cell: (x) => <StatusBadge map={asyncMap(c)} value={x.status ?? "PENDING"} /> },
    { header: c.colCash, numeric: true, cell: (x) => <Money m={x.cashAmount} /> },
    { header: c.colRestore, numeric: true, cell: (x) => <Money m={x.restoredCredit} /> },
    { header: c.colActions, stickyEnd: "always", cell: (x) => (
      <span className="flex flex-wrap gap-2">
        {canReview && x.reviewStatus === "REQUESTED" && (
          <>
            <Button size="sm" variant="outline" loading={quote.isPending} onClick={() => quote.mutate(x)}>{c.btnReview}</Button>
            <Button size="sm" variant="outline" onClick={() => reject(x)}>{c.btnReject}</Button>
          </>
        )}
        {offline && allow("commerce:mall:offline:refund:confirm") && ["APPROVED", "DISPATCHING", "UNKNOWN"].includes(x.reviewStatus ?? "") && x.cashAmount && x.cashAmount.minor !== "0" && (
          <Button size="sm" onClick={() => setPayoutFor(x)}>{c.btnPayout}</Button>
        )}
      </span>
    ) },
  ];
  return (
    <DrawerSection title={c.secRefunds} desc={c.secRefundsDesc}>
      <DataTable columns={columns} rows={d.refunds} error={src.error} onRetry={src.onRetry} rowKey={(x) => x.refundNo ?? ""} empty={c.refundsEmpty} />
      {review && <RefundApproveDialog c={c} storeNo={storeNo} orderNo={orderNo} refund={review.refund} quote={review.quote}
        onClose={() => setReview(null)} onDone={() => { setReview(null); refresh(); }} />}
      {payoutFor && <RefundPayoutDialog c={c} storeNo={storeNo} orderNo={orderNo} refund={payoutFor}
        onClose={() => setPayoutFor(null)} onDone={() => { setPayoutFor(null); refresh(); }} />}
      {dialog}
    </DrawerSection>
  );
}

// ── 线下核款面板 ──────────────────────────────────────────────────────

function OfflinePanel({ c, storeNo, d }: { c: MallCopy; storeNo: string; d: MallOrderDetailView }) {
  const allow = useCan();
  const exceptionLock = React.useContext(OfflineReviewLock);
  const orderNo = d.summary!.order!.orderNo!;
  const refresh = useRefreshOrder(storeNo, orderNo);
  const { confirm, dialog } = useConfirm();
  const ins = useQuery({ queryKey: ["mall-offline", storeNo, orderNo, "instructions"], retry: false,
    queryFn: () => api.offlineInstructions(storeNo, orderNo) });
  const claims = useQuery({ queryKey: ["mall-offline", storeNo, orderNo, "claims"], retry: false,
    queryFn: () => api.offlineClaims(storeNo, orderNo) });
  const [lastAction, setLastAction] = React.useState<MallOfflineActionView | null>(null);
  /** 正在核款：claimNo 为 null 表示不对应申报、直接录入到账 */
  const [confirming, setConfirming] = React.useState<{ claimNo: string | null } | null>(null);
  const review = useOfflineReview(usePendingKey("mall-confirm", storeNo, orderNo), storeNo, orderNo, (r) => { setLastAction(r); setConfirming(null); });
  // 动作号已经存下，离开再进来还能接着查，所以只在请求进行中不许关
  useDrawerLock(review.sending);

  const insErr = ins.error;
  const reason = isApiError(insErr) ? insErr.message : null;
  const notOffline = reason === "OFFLINE_INTENT_REQUIRED";
  const issue = useMutation({
    mutationFn: () => api.issueOfflineInstructions(storeNo, orderNo),
    onSuccess: () => { refresh(); notify.success(c.toastIssued); },
  });

  const resume = useMutation({
    mutationFn: () => api.recoverOfflineOrder(storeNo, orderNo),
    onSuccess: () => refresh(),
  });

  if (notOffline) return null;

  const decline = (cl: MallOfflineClaimView) => confirm({
    title: c.declineTitle, desc: c.declineDesc, requireReason: true,
    action: (r) => api.declineOfflineClaim(storeNo, orderNo, cl.claimNo, r).then(() => { refresh(); notify.success(c.toastDeclined); }),
  });

  const claimColumns: Column<MallOfflineClaimView>[] = [
    { header: c.colClaimNo, cell: (x) => <code className="txt-caption">{x.claimNo}</code> },
    { header: c.colClaimStatus, cell: (x) => <StatusBadge map={claimMap(c)} value={x.status} /> },
    { header: c.colDeclared, numeric: true, cell: (x) => <Money m={x.declaredAmount} /> },
    { header: c.colDeclaredAt, cell: (x) => fmtAt(x.declaredPaidAt) },
    { header: c.colBankReference, cell: (x) => <code className="txt-caption">{x.bankReference || "—"}</code> },
    { header: c.colReceipts, cell: (x) => <ClaimReceipts c={c} storeNo={storeNo} orderNo={orderNo} keys={x.evidenceKeys ?? []} /> },
    { header: c.colSubmittedAt, cell: (x) => fmtAt(x.submittedAt) },
    { header: c.colActions, stickyEnd: "always", cell: (x) => (x.status === "SUBMITTED" || x.status === "REVIEWING") ? (
      <span className="flex gap-2">
        {!paid && allow("commerce:mall:offline:confirm") && <Button size="sm" disabled={!ins.data || !!review.pending} onClick={() => { review.save.reset(); setConfirming({ claimNo: x.claimNo }); }}>{c.btnConfirmClaim}</Button>}
        {!paid && allow("commerce:mall:offline:review") && <Button size="sm" variant="outline" disabled={!!review.pending} onClick={() => decline(x)}>{c.btnDecline}</Button>}
      </span>
    ) : null },
  ];

  const paid = d.summary?.paymentStatus === "PAID";
  const closed = d.summary?.paymentStatus === "CLOSED";
  const unmatched = (d.paymentAttempts ?? []).filter((a) => a.errorCode === "MALL_UNMATCHED" && a.paymentNo);
  const pendingClaims = (claims.data ?? []).filter((x) => x.status === "SUBMITTED" || x.status === "REVIEWING").length;
  return (
    <DrawerSection title={c.secOffline} desc={c.secOfflineDesc}>
      {/* 三类状态并排，各说各的 */}
      <div className="mb-3 grid gap-2 md:grid-cols-3">
        <div className="rounded-card border border-border p-2">
          <div className="txt-caption text-muted-foreground">{c.stateClaim}</div>
          <div className="txt-body">{claims.data ? fill(c.stateClaimValue, { n: claims.data.length, p: pendingClaims }) : "—"}</div>
        </div>
        <div className="rounded-card border border-border p-2">
          <div className="txt-caption text-muted-foreground">{c.stateFunds}</div>
          <StatusBadge map={paymentMap(c)} value={d.summary?.paymentStatus ?? ""} />
          {unmatched.length > 0 && <Badge tone="danger" className="ms-2">{fill(c.unmatchedN, { n: unmatched.length })}</Badge>}
        </div>
        <div className="rounded-card border border-border p-2">
          <div className="txt-caption text-muted-foreground">{c.stateEntitlement}</div>
          <StatusBadge map={fulfillmentMap(c)} value={d.summary?.fulfillmentStatus ?? ""} />
        </div>
      </div>
      <Notice tone="info" className="mb-3">{c.offlineStatesNotice}</Notice>

      {reason === "OFFLINE_INSTRUCTIONS_NOT_ISSUED" ? (
        <div className="mb-3 flex flex-wrap items-center gap-2">
          <Badge tone="warning">{c.instructionsNotIssued}</Badge>
          {allow("commerce:mall:assisted:purchase") && <Button size="sm" loading={issue.isPending} onClick={() => issue.mutate()}>{c.btnIssue}</Button>}
        </div>
      ) : ins.error ? (
        <DataTable columns={[]} rows={undefined} error={showErr(ins.error)} onRetry={() => ins.refetch()} rowKey={() => ""} empty={c.claimsEmpty} />
      ) : ins.data && (
        <FieldGrid>
          <Field label={c.colPayable}><Money m={ins.data.payable} /></Field>
          <Field label={c.colDueAt}>{fmtAt(ins.data.paymentDueAt)}</Field>
          <Field label={c.colProfile}>{`${ins.data.profileNo} · v${ins.data.profileVersion}`}</Field>
          <Field label={c.colInstructions}>{Object.entries(ins.data.instructions).filter(([key])=>key!=="collectionMethod").map(([k, v]) => `${k}: ${v}`).join(" · ")}</Field>
        </FieldGrid>
      )}

      <DataTable columns={claimColumns} rows={claims.data} loading={claims.isLoading} error={claims.error && !notOffline ? showErr(claims.error) : undefined}
        onRetry={() => claims.refetch()} rowKey={(x) => x.claimNo} empty={ins.data?.collectionMethod === "SALES_COLLECTION" || d.quote?.collectionMethod === "SALES_COLLECTION" ? c.salesClaimsNotRequired : c.claimsEmpty} />

      {paid && pendingClaims > 0 && allow("commerce:mall:offline:confirm") && (
        <Button size="sm" loading={resume.isPending} onClick={() => resume.mutate()}>{c.btnResumeConfirmation}</Button>
      )}
      {resume.error && <Notice tone="danger">{resume.error.message}</Notice>}
      {lastAction && <div className="mt-2"><ActionResult c={c} r={lastAction} /></div>}

      {!paid && !closed && ins.data && (
        <div className="mt-3 flex flex-wrap gap-2">
          {allow("commerce:mall:offline:confirm") && <Button size="sm" variant="outline" disabled={!!review.pending} onClick={() => { review.save.reset(); setConfirming({ claimNo: null }); }}>{c.btnDirectConfirm}</Button>}
        </div>
      )}
      <OfflineReviewRecovery c={c} review={review} />
      {confirming && ins.data && (!review.pending || review.sending) && (
        <OfflineConfirmDialog c={c} storeNo={storeNo} orderNo={orderNo} instructions={ins.data} claimNo={confirming.claimNo}
          claim={(claims.data ?? []).find((x) => x.claimNo === confirming.claimNo)}
          review={review} onCancel={() => setConfirming(null)} />
      )}
      <ReceiptDocumentationSection c={c} storeNo={storeNo} orderNo={orderNo} />
      <CashRefundsSection key={`${storeNo}:${orderNo}`} kind="mall" scope={storeNo} orderNo={orderNo} canRelease={!paid&&!closed&&!review.pending} onChanged={refresh} onLock={exceptionLock} />
      {dialog}
    </DrawerSection>
  );
}

export function ReceiptDocumentationSection({c,storeNo,orderNo,canSupplement=true}:{c:MallCopy;storeNo:string;orderNo:string;canSupplement?:boolean}) {
  const allow=useCan();
  const docs=useQuery({queryKey:["mall-offline",storeNo,orderNo,"documentation"],queryFn:()=>api.offlineReceiptDocumentation(storeNo,orderNo),retry:false});
  const [selected,setSelected]=React.useState<string|null>(null);
  const review=useOfflineReview(usePendingKey("mall-supplement",storeNo,orderNo),storeNo,orderNo,()=>setSelected(null));
  useFinancialLock(`supplement:${storeNo}:${orderNo}`,review.sending);useDrawerLock(review.sending);
  return <div className="mt-4 space-y-3 border-t pt-3">
    <div className="txt-strong">{c.documentation}</div>
    {docs.error && <Notice tone="danger">{describeError(docs.error)}</Notice>}
    {docs.data?.confirmations.map(row=><div key={row.confirmationActionNo} className="space-y-2 rounded-card border p-3">
      <div className="flex flex-wrap items-center gap-2"><Badge>{row.complete?c.docsComplete:c.docsPending}</Badge>{row.testPayment && <Badge>{c.testReceipt}</Badge>}<span>{row.status}</span></div>
      <p className="txt-caption">{row.confirmationActionNo} · {fmtAt(row.confirmedAt)} · {row.operatorNo}</p>
      <p><Money m={row.actualAmount}/> · {row.collectorNo} · {row.collectionReference}</p>
      {row.evidenceKey && <ClaimReceipts c={c} storeNo={storeNo} orderNo={orderNo} keys={[row.evidenceKey]}/>}
      {row.supplements.map(item=><div key={item.actionNo} className="border-l-2 pl-3">
        <p className="txt-caption text-muted-foreground">{fmtAt(item.createdAt)} · {item.operatorNo}</p><p>{item.note}</p>
        <ClaimReceipts c={c} storeNo={storeNo} orderNo={orderNo} keys={item.evidenceKeys}/>
      </div>)}
      {canSupplement && allow("commerce:mall:offline:confirm") && ["APPLIED","UNMATCHED"].includes(row.status) && <Button size="sm" variant="outline" disabled={!!review.pending} onClick={()=>{review.save.reset();setSelected(row.confirmationActionNo);}}>{c.supplement}</Button>}
    </div>)}
    <OfflineReviewRecovery c={c} review={review}/>
    {selected && (!review.pending || review.sending) && <SupplementDialog c={c} storeNo={storeNo} orderNo={orderNo} confirmationActionNo={selected} review={review} onClose={()=>setSelected(null)}/>}
  </div>;
}
