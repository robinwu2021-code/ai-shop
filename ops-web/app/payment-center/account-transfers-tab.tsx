"use client";

// 支付设置 › 账户转移（near-pay /channel-account-transfers）：发起在渠道账户详情里，通过 / 驳回在审核待办，这里列出并在通过后执行。
import * as React from "react";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import type { BadgeTone } from "@/components/ui/badge";
import { FilterSelect } from "@/components/ui/filter-select";
import { DetailActions, DetailBody } from "@/components/ui/detail-drawer";
import type { ActionSpec } from "@/components/ui/action-host";
import type { Column } from "@/components/ui/data-table";
import { PayListPage, PayRefCell } from "@/app/payment-center/_kit/pay-kit";
import { TRANSFER_STATUSES, type ChannelAccountTransfer } from "@/app/payment-center/_api/types";
import { fmtTime } from "@/lib/utils";
import { useCopy } from "@/lib/use-copy";
import { DetailLoader, usePc, useRun, useTabList } from "./shared";
import { CHANNEL_ACCOUNT_EXTRAS_COPY } from "./channel-account-extras-copy";
import { MENU_V2_COPY } from "./menu-v2-copy";

const NAME = "channel-account-transfers";

export function AccountTransfersTab({ header }: { header: React.ReactNode }) {
  const c = usePc();
  const m = useCopy(MENU_V2_COPY);
  const run = useRun(NAME);
  const x = useCopy(CHANNEL_ACCOUNT_EXTRAS_COPY) as unknown as Record<string, string>;
  const statusMap = React.useMemo((): StatusMap<string> => {
    const tones: Record<string, BadgeTone> = { PENDING_APPROVAL: "warning", APPROVED: "info", EXECUTED: "success", REJECTED: "danger" };
    return Object.fromEntries(TRANSFER_STATUSES.map((v) => [v, { label: x[`st_${v}`] ?? v, tone: tones[v] ?? "muted" }]));
  }, [x]);
  const list = useTabList<ChannelAccountTransfer, { status: string }>(NAME, { status: "" },
    (api, q) => api.transfers.list({ ...q, keyword: undefined, payMerchantNo: q.keyword }));
  const { api } = list;

  const actions: ActionSpec<ChannelAccountTransfer>[] = [
    {
      key: "view", label: c.view, kind: "drawer", width: "w-[640px]", title: () => m.trDetailTitle,
      render: (ctx) => (
        <DetailLoader name={NAME} id={ctx.row!.transferNo} load={() => api.transfers.detail(ctx.row!.transferNo)}>
          {(d) => {
            const t = d.record;
            return <DetailBody sections={[{ title: c.sectionBasic, fields: [
              { label: m.trNo, value: <PayRefCell value={t.transferNo} /> },
              { label: m.trStatus, value: <StatusBadge value={t.status} map={statusMap} /> },
              { label: m.trAccount, value: t.payMerchantNo },
              { label: m.trFrom, value: t.fromMerchantNo },
              { label: m.trTo, value: t.toMerchantNo },
              { label: m.trApproval, value: t.approvalNo ? `${t.approvalNo} · ${t.approvalStatus ?? "—"}` : "—" },
              { label: m.trRequestedBy, value: `${t.requestedBy ?? "—"} · ${fmtTime(t.createdAt)}` },
              { label: m.trExecutedBy, value: t.executedAt ? `${t.executedBy ?? "—"} · ${fmtTime(t.executedAt)}` : "—" },
              { label: m.trEvidence, value: t.evidence, full: true },
            ] }]} actions={<DetailActions ctx={ctx} keys={t.status === "APPROVED" ? ["execute"] : []} />} />;
          }}
        </DetailLoader>
      ),
    },
    {
      key: "execute", label: m.trExecute, kind: "dialog", perm: "pay:channel-account:transfer:approve", visible: (r) => r?.status === "APPROVED",
      confirm: () => ({ title: m.trExecuteTitle, reasonHint: c.reasonHint }),
      run: (r, reason) => run(async () => {
        const fresh = await api.transfers.detail(r!.transferNo);
        return api.transfers.execute(r!.transferNo, { expectedVersion: fresh.version, reason });
      }),
    },
  ];

  const columns: Column<ChannelAccountTransfer>[] = [
    { header: m.trNo, cell: (r) => <PayRefCell value={r.transferNo} /> },
    { header: m.trAccount, cell: (r) => r.payMerchantNo },
    { header: m.trFrom, cell: (r) => r.fromMerchantNo },
    { header: m.trTo, cell: (r) => r.toMerchantNo },
    { header: m.trStatus, cell: (r) => <StatusBadge value={r.status} map={statusMap} /> },
    { header: m.trApproval, cell: (r) => r.approvalNo ?? "—" },
    { header: m.trCreated, cell: (r) => fmtTime(r.createdAt) },
  ];

  return (
    <PayListPage<ChannelAccountTransfer>
      header={header}
      help={m.trDesc}
      search={list.keyword}
      onSearch={list.setKeyword}
      searchPlaceholder={m.trSearch}
      filters={<FilterSelect value={list.filters.status} onChange={(v) => list.setFilter("status", v)} options={statusMap} allLabel={c.allStatus} />}
      query={list.query}
      page={list.page}
      size={list.size}
      onPage={list.setPage}
      onSize={list.setSize}
      columns={columns}
      rowKey={(r) => r.transferNo}
      actions={actions}
      empty={m.trEmpty}
    />
  );
}
