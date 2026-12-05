"use client";

// 退款复核队列（near-pay /refund-reviews）：待一审的退款，通过 / 驳回必填原因；复核人不能是申请人（后端强制）。
import * as React from "react";
import { useCopy } from "@/lib/use-copy";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { DetailActions, DetailBody } from "@/components/ui/detail-drawer";
import type { ActionSpec } from "@/components/ui/action-host";
import type { Column } from "@/components/ui/data-table";
import { PayListPage, PayRefCell } from "@/app/payment-center/_kit/pay-kit";
import { payCenterHref } from "@/app/payment-center/module";
import { REFUND_REVIEW_STATUSES, type RefundReviewRow } from "@/app/payment-center/_api/types";
import { fmtTime, money } from "@/lib/utils";
import { useRun, useTabList, usePc } from "./shared";
import { P13_COPY } from "./p13-copy";

const NAME = "refund-reviews";

export function RefundReviewsTab({ header }: { header: React.ReactNode }) {
  const c = usePc();
  const m = useCopy(P13_COPY);
  const run = useRun(NAME);
  const statusMap = React.useMemo<StatusMap<string>>(() => Object.fromEntries(REFUND_REVIEW_STATUSES.map((v) => [v,
    { label: (m as unknown as Record<string, string>)[`st_rvst_${v}`] ?? v, tone: v === "APPROVED" ? "success" : v === "REJECTED" ? "danger" : "warning" }])), [m]);
  const list = useTabList<RefundReviewRow, Record<string, never>>(NAME, {}, async (api, q) => {
    const all = await api.refundReviews.list({});
    const kw = String(q.keyword ?? "").trim().toLowerCase();
    const hit = kw ? all.filter((r) => r.refundNo.toLowerCase().includes(kw) || r.payOrderNo.toLowerCase().includes(kw) || r.storeNo.toLowerCase().includes(kw)) : all;
    const page = Number(q.page), size = Number(q.size);
    return { records: hit.slice((page - 1) * size, page * size), total: hit.length };
  });
  const { api } = list;
  const orderHref = (no: string) => `${payCenterHref("orders")}&action=view&id=${encodeURIComponent(no)}`;
  const decide = (decision: "APPROVE" | "REJECT") => (r: RefundReviewRow | null, reason: string) =>
    run(() => api.refundReviews.review(r!.refundNo, { decision, reason }));
  const pending = (r: RefundReviewRow | null) => !!r && r.reviewStatus === "PENDING_FIRST";

  const actions: ActionSpec<RefundReviewRow>[] = [
    {
      key: "view", label: c.view, kind: "drawer", width: "w-[600px]", title: () => m.rvDetailTitle,
      render: (ctx) => {
        const r = ctx.row!;
        return (
          <DetailBody
            sections={[{ title: c.sectionBasic, fields: [
              { label: m.rvRefundNo, value: <PayRefCell value={r.refundNo} /> },
              { label: c.orderNo, value: <PayRefCell value={r.payOrderNo} href={orderHref(r.payOrderNo)} /> },
              { label: m.rvReviewStatus, value: <StatusBadge value={r.reviewStatus} map={statusMap} /> },
              { label: c.colAmount, value: money(r.amountMinor, r.currency) },
              { label: c.merchantNo, value: r.merchantNo },
              { label: m.rvStore, value: r.storeNo },
              { label: m.rvTerminal, value: r.terminalNo ?? "—" },
              { label: m.rvRequestedBy, value: r.requestedBy ?? "—" },
              { label: m.rvOrderOperator, value: r.orderOperator ?? "—" },
              { label: m.rvRule, value: r.reviewRuleNo ? `${r.reviewRuleNo} · ${m.ruRevision} ${r.reviewRuleRevision ?? "—"}` : "—" },
              { label: c.colCreated, value: fmtTime(r.createdAt) },
              { label: c.reasonField, value: r.reason ?? "—", full: true },
              { label: m.rvReviewStatus, value: m.rvSameHint, full: true },
            ] }]}
            actions={<DetailActions ctx={ctx} keys={["reject", "approve"]} />}
          />
        );
      },
    },
    { key: "approve", label: m.rvApprove, kind: "dialog", perm: "pay:refund-review:approve", visible: pending,
      confirm: () => ({ title: m.rvApproveTitle, desc: m.rvApproveDesc, reasonHint: c.reasonHint }), run: decide("APPROVE") },
    { key: "reject", label: m.rvReject, kind: "dialog", perm: "pay:refund-review:approve", danger: true, visible: pending,
      confirm: () => ({ title: m.rvRejectTitle, desc: m.rvRejectDesc, danger: true, reasonHint: c.reasonHint }), run: decide("REJECT") },
  ];

  const columns: Column<RefundReviewRow>[] = [
    { header: m.rvRefundNo, cell: (r) => <PayRefCell value={r.refundNo} /> },
    { header: c.orderNo, cell: (r) => <PayRefCell value={r.payOrderNo} href={orderHref(r.payOrderNo)} /> },
    { header: m.rvStore, cell: (r) => r.storeNo },
    { header: m.rvTerminal, cell: (r) => r.terminalNo ?? "—" },
    { header: c.colAmount, numeric: true, cell: (r) => money(r.amountMinor, r.currency) },
    { header: m.rvRequestedBy, cell: (r) => r.requestedBy ?? "—" },
    { header: m.rvReviewStatus, cell: (r) => <StatusBadge value={r.reviewStatus} map={statusMap} /> },
    { header: c.colCreated, cell: (r) => fmtTime(r.createdAt) },
  ];

  return (
    <PayListPage<RefundReviewRow>
      header={header}
      help={m.rvDesc}
      search={list.keyword}
      onSearch={list.setKeyword}
      query={list.query}
      page={list.page}
      size={list.size}
      onPage={list.setPage}
      onSize={list.setSize}
      columns={columns}
      rowKey={(r) => r.refundNo}
      actions={actions}
      empty={m.rvEmpty}
    />
  );
}
