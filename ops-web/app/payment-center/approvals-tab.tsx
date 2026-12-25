"use client";

// 审核待办（near-pay v2 简单审批 OpsApprovalRequestController）：表格 + 行操作。
// 列表：GET /approval-requests（只列当前操作人有审批权限的待审单，不分页）；
// 行操作：查看（列表行自带标题、摘要、变更内容，不另取详情）· 通过（POST …/approve，可不写说明）· 驳回（POST …/reject，原因 ≥2 字）。
// 提交人不能审批自己的申请由服务端判定（拒绝时提示原因）。提交审批仍在各来源页走 POST /approvals。
import * as React from "react";
import { StatusBadge } from "@/components/ui/status-badge";
import { DetailActions, DetailBody } from "@/components/ui/detail-drawer";
import type { ActionSpec } from "@/components/ui/action-host";
import type { Column } from "@/components/ui/data-table";
import { PayListPage, PayRefCell } from "@/app/payment-center/_kit/pay-kit";
import type { ApprovalFact, ApprovalRequestRow } from "@/app/payment-center/_api/types";
import { fmtTime } from "@/lib/utils";
import { useCopy } from "@/lib/use-copy";
import { MiniTable, slicePage, usePc, useRun, useStatusMap, useTabList } from "./shared";
import { MENU_V2_COPY } from "./menu-v2-copy";

const NAME = "approvals";

export function ApprovalsTab({ header }: { header: React.ReactNode }) {
  const c = usePc();
  const m = useCopy(MENU_V2_COPY);
  const run = useRun(NAME);
  const statusMap = useStatusMap("ap", ["PENDING", "APPROVED", "REJECTED"], { APPROVED: "success", REJECTED: "danger", PENDING: "info" });
  const list = useTabList<ApprovalRequestRow, Record<string, never>>(NAME, {}, async (api, q) => slicePage((await api.approvals.requests()).records, q));
  const { api } = list;

  const actions: ActionSpec<ApprovalRequestRow>[] = [
    {
      key: "view", label: c.view, kind: "drawer", width: "w-[720px]", title: () => m.apDetailTitle,
      render: (ctx) => {
        const a = ctx.row!;
        return (
          <DetailBody
            sections={[
              { title: c.sectionBasic, fields: [
                { label: m.apNo, value: <PayRefCell value={a.approvalNo} /> },
                { label: c.colStatus, value: <StatusBadge value={a.status} map={statusMap} /> },
                { label: m.apTitle, value: a.title ?? a.subjectType, full: true },
                { label: m.apProcess, value: a.processName ?? a.subjectType },
                { label: m.apSubject, value: `${a.subjectType} · ${a.subjectRef}` },
                { label: m.apRevision, value: String(a.revision) },
                { label: m.apSubmittedBy, value: a.submittedBy ?? "—" },
                { label: m.apSubmittedAt, value: fmtTime(a.submittedAt) },
                { label: m.apSummary, value: a.summary ?? "—", full: true },
              ] },
              { title: m.apFacts, content: <MiniTable<ApprovalFact> rows={a.facts ?? []} rowKey={(f) => f.label} empty={m.apNoFacts} columns={[
                { header: m.apFactLabel, cell: (f) => f.label },
                { header: m.apFactBefore, cell: (f) => f.before ?? "—" },
                { header: m.apFactValue, cell: (f) => f.value ?? "—" },
              ]} /> },
            ]}
            actions={<DetailActions ctx={ctx} keys={a.status === "PENDING" ? ["reject", "approve"] : []} />}
          />
        );
      },
    },
    {
      key: "approve", label: m.apApprove, kind: "confirm", perm: "pay:approval:review", visible: (r) => r?.status === "PENDING",
      confirm: () => ({ title: m.apApproveTitle }),
      run: (r) => run(() => api.approvals.approveRequest(r!.approvalNo)),
    },
    {
      key: "reject", label: m.apReject, kind: "dialog", perm: "pay:approval:review", danger: true, visible: (r) => r?.status === "PENDING",
      confirm: () => ({ title: m.apRejectTitle, danger: true, reasonHint: c.reasonHint }),
      run: (r, reason) => run(() => api.approvals.rejectRequest(r!.approvalNo, reason)),
    },
  ];

  const columns: Column<ApprovalRequestRow>[] = [
    { header: m.apNo, cell: (r) => <PayRefCell value={r.approvalNo} /> },
    { header: m.apTitle, cell: (r) => r.title ?? r.subjectType },
    { header: m.apProcess, cell: (r) => r.processName ?? "—" },
    { header: m.apSubject, cell: (r) => r.subjectRef },
    { header: m.apSubmittedBy, cell: (r) => r.submittedBy ?? "—" },
    { header: m.apSubmittedAt, cell: (r) => fmtTime(r.submittedAt) },
    { header: c.colStatus, cell: (r) => <StatusBadge value={r.status} map={statusMap} /> },
  ];

  return (
    <PayListPage<ApprovalRequestRow>
      header={header}
      help={m.apDesc}
      query={list.query}
      page={list.page}
      size={list.size}
      onPage={list.setPage}
      onSize={list.setSize}
      columns={columns}
      rowKey={(r) => r.approvalNo}
      actions={actions}
      empty={m.apEmpty}
    />
  );
}
