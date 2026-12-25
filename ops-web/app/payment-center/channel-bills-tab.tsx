"use client";

// 结算 › 渠道账单（near-pay OpsChannelBillController）：先选渠道账户，表格列出该账户导入的账单与最近一次对账的差异数；
// 查看抽屉给账单信息和账单行（可只看有差异的行）。导入、重跑对账放第二步（POST /channel-bills、/{no}/runs）。
import * as React from "react";
import { useQuery } from "@tanstack/react-query";
import { CheckboxField } from "@/components/ui/checkbox";
import { FilterSelect } from "@/components/ui/filter-select";
import { Skeleton, ErrorState, Pagination } from "@/components/ui/misc";
import { DetailBody } from "@/components/ui/detail-drawer";
import type { ActionSpec } from "@/components/ui/action-host";
import type { Column } from "@/components/ui/data-table";
import { PayListPage, PayRefCell } from "@/app/payment-center/_kit/pay-kit";
import type { PayCenterApi } from "@/app/payment-center/_api/api";
import type { ChannelAccountRow, ChannelBillLine, ChannelBillRow } from "@/app/payment-center/_api/types";
import { fmtTime } from "@/lib/utils";
import { useCopy, type PageCopy } from "@/lib/use-copy";
import { MiniTable, amt, usePc, useTabList } from "./shared";
import { MENU_V2_COPY } from "./menu-v2-copy";

const NAME = "channel-bills";
type M = typeof MENU_V2_COPY extends PageCopy<infer T> ? T : never;

/** near-pay 每页最多 100 条（超过回 400） */
const MAX_SIZE = 100;

/** 渠道账户下拉要全量：逐页取完，否则第 101 个账户的账单在这页查不到 */
export async function allAccounts(api: PayCenterApi): Promise<ChannelAccountRow[]> {
  const rows: ChannelAccountRow[] = [];
  for (let page = 1; ; page++) {
    const p = await api.channelAccounts.list({ page, size: MAX_SIZE });
    rows.push(...p.records);
    if (!p.records.length || rows.length >= p.total) return rows;
  }
}

export function ChannelBillsTab({ header }: { header: React.ReactNode }) {
  const c = usePc();
  const m = useCopy(MENU_V2_COPY);
  const list = useTabList<ChannelBillRow, { accountNo: string }>(NAME, { accountNo: "" }, (api, q) =>
    q.accountNo ? api.channelBills.list({ ...q, keyword: undefined, accountNo: String(q.accountNo) }) : Promise.resolve({ records: [], total: 0 }));
  const { api } = list;
  const accounts = useQuery({ queryKey: ["pay-center", NAME, "accounts", api.source], queryFn: () => allAccounts(api), retry: false });
  const accountOptions = (accounts.data ?? []).map((a) => ({ value: a.payMerchantNo, label: `${a.payMerchantNo} · ${a.payChannel}${a.merchantName ? ` · ${a.merchantName}` : ""}` }));
  // 账单必须按账户查：没选时默认第一个账户
  const first = accountOptions[0]?.value;
  const { setFilter } = list;
  const picked = list.filters.accountNo;
  React.useEffect(() => { if (!picked && first) setFilter("accountNo", first); }, [picked, first, setFilter]);

  const actions: ActionSpec<ChannelBillRow>[] = [{
    key: "view", label: c.view, kind: "drawer", width: "w-[860px]", title: () => m.cbDetailTitle,
    render: (ctx) => {
      const b = ctx.row!;
      return <DetailBody sections={[
        { title: c.sectionBasic, fields: [
          { label: m.cbNo, value: <PayRefCell value={b.statementNo} /> },
          { label: m.cbAccount, value: b.accountNo },
          { label: m.cbBillDate, value: b.billDate },
          { label: m.cbFileVersion, value: String(b.fileVersion) },
          { label: m.cbTimezone, value: b.timezone },
          { label: m.cbFormat, value: b.formatVersion },
          { label: m.cbRows, value: String(b.rowCount) },
          { label: m.cbLastRun, value: b.lastRunNo ? `${b.lastRunNo} · ${b.lastRunStatus ?? "—"}` : "—" },
          { label: m.cbDifferences, value: String(b.lastRunDifferences) },
          { label: m.cbCreated, value: fmtTime(b.createdAt) },
          { label: m.cbFile, value: b.fileRef, full: true },
          { label: m.cbHash, value: <span className="break-all font-mono txt-caption">{b.fileHash}</span>, full: true },
        ] },
        { title: m.cbLines, content: <BillLines api={api} statementNo={b.statementNo} m={m} /> },
      ]} />;
    },
  }];

  const columns: Column<ChannelBillRow>[] = [
    { header: m.cbNo, cell: (r) => <PayRefCell value={r.statementNo} /> },
    { header: m.cbBillDate, cell: (r) => r.billDate },
    { header: m.cbFileVersion, numeric: true, cell: (r) => r.fileVersion },
    { header: m.cbRows, numeric: true, cell: (r) => r.rowCount },
    { header: m.cbLastRunStatus, cell: (r) => r.lastRunStatus ?? "—" },
    { header: m.cbDifferences, numeric: true, cell: (r) => r.lastRunDifferences },
    { header: m.cbCreated, cell: (r) => fmtTime(r.createdAt) },
  ];

  return (
    <PayListPage<ChannelBillRow>
      header={header}
      help={m.cbDesc}
      filters={<FilterSelect aria-label={m.cbAccount} value={list.filters.accountNo} onChange={(v) => list.setFilter("accountNo", v)} options={accountOptions} allLabel={m.cbPickAccount} />}
      query={list.query}
      page={list.page}
      size={list.size}
      onPage={list.setPage}
      onSize={list.setSize}
      columns={columns}
      rowKey={(r) => r.statementNo}
      actions={actions}
      empty={list.filters.accountNo ? m.cbEmpty : m.cbPickAccount}
    />
  );
}

function BillLines({ api, statementNo, m }: { api: PayCenterApi; statementNo: string; m: M }) {
  const [diffOnly, setDiffOnly] = React.useState(false);
  const [page, setPage] = React.useState(1);
  const [size, setSize] = React.useState(20);
  const q = useQuery({
    queryKey: ["pay-center", NAME, "lines", api.source, statementNo, diffOnly, page, size],
    queryFn: () => api.channelBills.lines(statementNo, { page, size, differencesOnly: diffOnly || undefined }),
  });
  return (
    <div className="space-y-2">
      <CheckboxField label={m.cbDiffOnly} checked={diffOnly} onChange={(v) => { setDiffOnly(v === true); setPage(1); }} />
      {q.isPending ? <Skeleton className="h-24 w-full" /> : q.error ? <ErrorState error={q.error} onRetry={() => void q.refetch()} /> : <>
        <MiniTable<ChannelBillLine> rows={q.data.records} rowKey={(r) => r.rowKey} empty={m.cbNoLines} columns={[
          { header: m.cbLineType, cell: (r) => r.lineType },
          { header: m.cbChannelTradeNo, cell: (r) => r.channelTradeNo ?? "—" },
          { header: m.cbOutTradeNo, cell: (r) => r.outTradeNo ?? "—" },
          { header: m.cbAmount, numeric: true, cell: (r) => amt(r.amountMinor, r.currency) },
          { header: m.cbFee, numeric: true, cell: (r) => (r.feeMinor == null ? "—" : amt(r.feeMinor, r.currency)) },
          { header: m.cbOccurredAt, cell: (r) => fmtTime(r.occurredAt) },
          { header: m.cbDifference, cell: (r) => (r.differenceNo ? `${r.differenceKind ?? ""} · ${r.differenceStatus ?? ""}` : "—") },
        ]} />
        <Pagination page={page} size={size} total={q.data.total} onPage={setPage} onSize={(n) => { setSize(n); setPage(1); }} />
      </>}
    </div>
  );
}
