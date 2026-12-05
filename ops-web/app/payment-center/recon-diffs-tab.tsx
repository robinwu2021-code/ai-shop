"use client";

// 结算 › 对账 › 对账差异（FI11）。交易流水 /attempts 在 v2 已返回 410，已下架；尝试记录看订单详情的日志。契约：near-pay docs/api/handbook/08-运营端P3a接口落地.md。
import * as React from "react";
import { useQuery } from "@tanstack/react-query";
import { StatusBadge } from "@/components/ui/status-badge";
import { FilterSelect } from "@/components/ui/filter-select";
import { DetailActions, DetailBody } from "@/components/ui/detail-drawer";
import { ActionForm } from "@/components/ui/action-form";
import { Notice } from "@/components/ui/notice";
import type { ActionSpec } from "@/components/ui/action-host";
import type { Column } from "@/components/ui/data-table";
import { PayListPage, PayRefCell, useDraftOperator } from "@/app/payment-center/_kit/pay-kit";
import { payCenterHref } from "@/app/payment-center/module";
import { RECON_DIFF_STATUSES, RECON_DIFF_TYPES, type ReconDiffRow } from "@/app/payment-center/_api/types";
import { fmtTime } from "@/lib/utils";
import { DetailLoader, useRun, useStatusMap, useTabList, usePc, usePayCenterApi, amt, useInstanceCurrency } from "./shared";

const orderHref = (no: string) => `${payCenterHref("orders")}&action=view&id=${encodeURIComponent(no)}`;

export function ReconDiffsTab({ header }: { header: React.ReactNode }) {
  const c = usePc();
  const operator = useDraftOperator();
  const run = useRun("recon-diffs");
  const api = usePayCenterApi();
  const statusMap = useStatusMap("rdiff", RECON_DIFF_STATUSES, { PENDING: "warning", RESOLVED: "success" });
  const typeMap = useStatusMap("dtype", RECON_DIFF_TYPES);
  const srcMap = useStatusMap("src", ["SELF_CHECK", "CHANNEL_BILL"]);
  const cur = useInstanceCurrency();
  // 覆盖范围必须显示：渠道账单未接入时「零差异」不代表账平（契约要求）
  const coverage = useQuery({ queryKey: ["pay-center", "recon-diffs", "coverage", api.source], queryFn: () => api.reconDiffs.coverage() });
  const list = useTabList<ReconDiffRow, { status: string; diffType: string }>("recon-diffs", { status: "PENDING", diffType: "" }, (a, q) => a.reconDiffs.list({ ...q, keyword: undefined, differenceNo: q.keyword }));
  const versionOf = async (no: string) => (await api.reconDiffs.detail(no)).version;
  const actions: ActionSpec<ReconDiffRow>[] = [
    {
      key: "view", label: c.view, kind: "drawer", width: "w-[560px]", title: () => c.reconDetailTitle,
      render: (ctx) => (
        <DetailLoader name="recon-diffs" id={ctx.row!.differenceNo} load={() => api.reconDiffs.detail(ctx.row!.differenceNo)}>
          {(d) => {
            const r = d.record.difference;
            return (
              <DetailBody
                sections={[{ title: c.sectionBasic, fields: [
                  { label: c.differenceNo, value: <PayRefCell value={r.differenceNo} /> },
                  { label: c.colStatus, value: <StatusBadge value={r.status} map={statusMap} /> },
                  { label: c.diffType, value: typeMap[r.diffType]?.label ?? r.diffType },
                  { label: c.sourceLabel, value: srcMap[r.source]?.label ?? r.source },
                  { label: c.axis, value: r.axis },
                  { label: c.colChannel, value: r.payChannel },
                  { label: c.paymentNo, value: r.paymentNo },
                  { label: c.orderNo, value: r.orderNo ? <PayRefCell value={r.orderNo} href={orderHref(r.orderNo)} /> : "—" },
                  { label: c.channelAmountLabel, value: r.channelAmountMinor != null ? amt(r.channelAmountMinor, cur) : "—" },
                  { label: c.platformAmountLabel, value: r.platformAmountMinor != null ? amt(r.platformAmountMinor, cur) : "—" },
                  { label: c.diffAmount, value: r.diffMinor != null ? amt(r.diffMinor, cur) : "—" },
                  { label: c.claimedBy, value: d.record.claimedBy },
                  { label: c.bizDate, value: r.billDate },
                  { label: c.colCreated, value: fmtTime(r.createdAt) },
                  { label: c.memo, value: r.note, full: true },
                  { label: c.resolution, value: r.resolution, full: true },
                ] }]}
                actions={<DetailActions ctx={ctx} keys={d.allowedActions.filter((a) => a === "claim" || a === "close")} />}
              />
            );
          }}
        </DetailLoader>
      ),
    },
    { key: "claim", label: c.claimDiff, kind: "confirm", perm: "pay:recon-diff:manage", visible: (r) => r?.status === "PENDING",
      confirm: () => ({ title: c.claimDiffTitle }),
      run: (r) => run(async () => api.reconDiffs.claim(r!.differenceNo, { expectedVersion: await versionOf(r!.differenceNo), reason: c.claimDiffReason })) },
    {
      key: "close", label: c.closeDiff, kind: "drawer", perm: "pay:recon-diff:manage", title: () => c.closeDiffTitle, visible: (r) => r?.status === "PENDING",
      render: (ctx) => (
        <ActionForm notify={false}
          fields={[
            { key: "outcome", label: c.closeOutcome, type: "select", required: true, options: [{ value: "RESOLVED", label: c.outcomeResolved }, { value: "IGNORED", label: c.outcomeIgnored }] },
            { key: "reason", label: c.resolution, type: "textarea", required: true, maxLength: 255, rows: 3, help: c.closeReasonHelp },
          ]}
          initial={{ outcome: "RESOLVED", reason: "" }}
          draft={operator ? { operator, page: "pay-recon-diffs", action: "close", id: ctx.row!.differenceNo } : null}
          baseVersion={ctx.row!.version}
          onSubmit={(v) => run(async () => api.reconDiffs.close(ctx.row!.differenceNo, { expectedVersion: await versionOf(ctx.row!.differenceNo), reason: String(v.reason), outcome: v.outcome as "RESOLVED" }))}
          onDone={ctx.back ?? ctx.close} />
      ),
    },
  ];
  const columns: Column<ReconDiffRow>[] = [
    { header: c.differenceNo, cell: (r) => <PayRefCell value={r.differenceNo} /> },
    { header: c.diffType, cell: (r) => typeMap[r.diffType]?.label ?? r.diffType },
    { header: c.colChannel, cell: (r) => r.payChannel ?? "—" },
    { header: c.orderNo, cell: (r) => r.orderNo ?? "—" },
    { header: c.diffAmount, numeric: true, cell: (r) => (r.diffMinor != null ? amt(r.diffMinor, cur) : "—") },
    { header: c.sourceLabel, cell: (r) => srcMap[r.source]?.label ?? r.source },
    { header: c.colStatus, cell: (r) => <StatusBadge value={r.status} map={statusMap} /> },
    { header: c.colCreated, cell: (r) => fmtTime(r.createdAt) },
  ];
  return (
    <PayListPage<ReconDiffRow> header={header} help={c.reconDesc}
      notice={coverage.data && <Notice tone={coverage.data.channelBillConnected ? "info" : "warning"} className="mb-4">{coverage.data.channelBillConnected ? c.coverageOk : c.coverageWarn}</Notice>}
      search={list.keyword} onSearch={list.setKeyword} searchPlaceholder={c.reconSearch}
      filters={<>
        <FilterSelect value={list.filters.status} onChange={(v) => list.setFilter("status", v)} options={statusMap} allLabel={c.allStatus} />
        <FilterSelect value={list.filters.diffType} onChange={(v) => list.setFilter("diffType", v)} options={typeMap} allLabel={c.diffType} />
      </>}
      query={list.query} page={list.page} size={list.size} onPage={list.setPage} onSize={list.setSize}
      columns={columns} rowKey={(r) => r.differenceNo} actions={actions} resolve={(id) => api.reconDiffs.detail(id).then((d) => d.record.difference)}
      draftPage="pay-recon-diffs" empty={c.emptyReconDiffs} />
  );
}
