"use client";

// 支付设置 › 渠道账户（near-pay GET /channel-accounts）：全部账户一张表，查看抽屉里做核验、启停、只退款、产品开关、门店绑定、账户转移。
// 渠道密钥由部署导入（near-pay.channel-credentials.import），页面不录入。
import * as React from "react";
import { StatusBadge } from "@/components/ui/status-badge";
import { FilterSelect } from "@/components/ui/filter-select";
import type { ActionSpec } from "@/components/ui/action-host";
import type { Column } from "@/components/ui/data-table";
import { PayListPage, PayRefCell } from "@/app/payment-center/_kit/pay-kit";
import type { ChannelAccountRow } from "@/app/payment-center/_api/types";
import { fmtMarketTime } from "@/lib/utils";
import { useCopy } from "@/lib/use-copy";
import { useRun, useTabList } from "./shared";
import { AccountDetailView, ActivationCell, useAac, useActivationMap, useCac, useMaps } from "./channel-accounts";
import { MENU_V2_COPY } from "./menu-v2-copy";
import { EnvBadge, envOf, formalChannel, useEnvc } from "./channel-env";

const NAME = "channel-accounts";

export function ChannelAccountsTab({ header }: { header: React.ReactNode }) {
  const m = useCopy(MENU_V2_COPY);
  const cac = useCac();
  const maps = useMaps(cac);
  const x = useAac();
  const actMap = useActivationMap();
  const run = useRun(NAME);
  const ev = useEnvc();
  // 环境筛选传 near-pay 的 testMode（true 测试 / false 正式）
  const envFilter = React.useMemo(() => ({ true: { label: ev.envSandbox, tone: "warning" as const }, false: { label: ev.envProduction, tone: "success" as const } }), [ev]);
  const list = useTabList<ChannelAccountRow, { status: string; verificationStatus: string; testMode: string }>(NAME, { status: "", verificationStatus: "", testMode: "" },
    (api, q) => api.channelAccounts.list({ ...q, testMode: q.testMode || undefined, keyword: undefined, payMerchantNo: q.keyword }));
  const { api } = list;

  const actions: ActionSpec<ChannelAccountRow>[] = [{
    key: "view", label: cac.open, kind: "drawer", width: "w-[760px]", title: () => m.caDetailTitle,
    render: (ctx) => <AccountDetailView api={api} no={ctx.row!.payMerchantNo} run={run} />,
  }];

  const columns: Column<ChannelAccountRow>[] = [
    { header: m.caNo, cell: (r) => <PayRefCell value={r.payMerchantNo} /> },
    { header: m.caOwner, cell: (r) => r.ownerType },
    { header: m.caMerchant, cell: (r) => r.merchantName || r.merchantNo || "—" },
    { header: m.caChannel, cell: (r) => formalChannel(r) },
    { header: ev.envCol, cell: (r) => <EnvBadge env={envOf(r)} /> },
    { header: m.caMarket, cell: (r) => `${r.market} · ${r.currency}` },
    { header: m.caChannelMerchantId, cell: (r) => r.channelMerchantId },
    { header: m.caVerification, cell: (r) => <StatusBadge value={r.verificationStatus} map={maps.verify} /> },
    { header: m.caStatus, cell: (r) => <StatusBadge value={r.status} map={maps.account} /> },
    { header: x.colActivation, cell: (r) => <ActivationCell row={r} map={actMap} /> },
    { header: m.caBound, numeric: true, cell: (r) => r.boundStoreCount },
    { header: m.caUpdated, cell: (r) => fmtMarketTime(r.updatedAt, r.market) },
  ];

  return (
    <PayListPage<ChannelAccountRow>
      header={header}
      help={m.caDesc}
      search={list.keyword}
      onSearch={list.setKeyword}
      searchPlaceholder={m.caSearch}
      filters={<>
        <FilterSelect value={list.filters.status} onChange={(v) => list.setFilter("status", v)} options={maps.account} allLabel={m.caStatus} />
        <FilterSelect value={list.filters.verificationStatus} onChange={(v) => list.setFilter("verificationStatus", v)} options={maps.verify} allLabel={m.caVerification} />
        <FilterSelect value={list.filters.testMode} onChange={(v) => list.setFilter("testMode", v)} options={envFilter} allLabel={ev.envAll} />
      </>}
      query={list.query}
      page={list.page}
      size={list.size}
      onPage={list.setPage}
      onSize={list.setSize}
      columns={columns}
      rowKey={(r) => r.payMerchantNo}
      actions={actions}
      empty={m.caEmpty}
    />
  );
}
