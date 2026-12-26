"use client";

// 支付设置 › 测试商户（near-pay /test-merchants）：平台验收用的合成商户。表格 = 名称以 [TEST] 开头的商户；页面操作 = 新建测试商户。
// 只在 near-pay.ops.test-merchants.enabled 且渠道模式为沙箱 / 模拟时可建（context.enabled）。
import * as React from "react";
import { useQuery } from "@tanstack/react-query";
import { StatusBadge } from "@/components/ui/status-badge";
import { Notice } from "@/components/ui/notice";
import type { Column } from "@/components/ui/data-table";
import type { ActionSpec } from "@/components/ui/action-host";
import { DetailBody } from "@/components/ui/detail-drawer";
import { PayListPage, PayRefCell } from "@/app/payment-center/_kit/pay-kit";
import { MERCHANT_STATUSES, type MerchantRow } from "@/app/payment-center/_api/types";
import { fmtMarketTime } from "@/lib/utils";
import { useCopy } from "@/lib/use-copy";
import { usePc, useRun, useStatusMap, useTabList } from "./shared";
import { useMerchantPageActions } from "./merchant-workspace";
import { MENU_V2_COPY } from "./menu-v2-copy";

const NAME = "test-merchants";
/** OpsTestMerchantService 建的商户名固定为「[TEST] 蓝新进件-<批次号>」 */
const TEST_PREFIX = "[TEST]";

export function TestMerchantsTab({ header }: { header: React.ReactNode }) {
  const c = usePc();
  const m = useCopy(MENU_V2_COPY);
  const run = useRun(NAME);
  const statusMap = useStatusMap("merchant", MERCHANT_STATUSES, { ACTIVE: "success", SUSPENDED: "warning" });
  const list = useTabList<MerchantRow, Record<string, never>>(NAME, {}, async (api, q) => {
    const r = await api.merchants.list({ ...q, keyword: TEST_PREFIX });
    const records = r.records.filter((x) => x.displayName.startsWith(TEST_PREFIX));
    return { records, total: records.length === r.records.length ? r.total : records.length };
  });
  const { api } = list;
  const ctx = useQuery({ queryKey: ["pay-center", NAME, "context", api.source], queryFn: () => api.merchants.testContext(), retry: false, staleTime: 5 * 60_000 });
  const pageActions = useMerchantPageActions(api, run).filter((x) => x.key === "createTest");

  const actions: ActionSpec<MerchantRow>[] = [{
    key: "view", label: c.view, kind: "drawer", width: "w-[560px]", title: () => c.merchantDetailTitle,
    render: (ctx) => {
      const r = ctx.row!;
      return <DetailBody sections={[{ title: c.sectionBasic, fields: [
        { label: c.merchantNo, value: <PayRefCell value={r.merchantNo} /> },
        { label: c.merchantName, value: r.displayName },
        { label: c.colStatus, value: <StatusBadge value={r.status} map={statusMap} /> },
        { label: c.storeCount, value: r.storeCount },
        { label: c.colCreated, value: fmtMarketTime(r.createdAt, r.market) },
      ] }]} />;
    },
  }];
  const columns: Column<MerchantRow>[] = [
    { header: c.merchantNo, cell: (r) => <PayRefCell value={r.merchantNo} /> },
    { header: c.merchantName, cell: (r) => r.displayName },
    { header: c.colStatus, cell: (r) => <StatusBadge value={r.status} map={statusMap} /> },
    { header: c.storeCount, numeric: true, cell: (r) => r.storeCount },
    { header: c.colCreated, cell: (r) => fmtMarketTime(r.createdAt, r.market) },
  ];

  return (
    <PayListPage<MerchantRow>
      header={header}
      help={m.tmDesc}
      notice={ctx.data && !ctx.data.enabled ? <Notice tone="info">{m.tmDisabled}</Notice> : undefined}
      query={list.query}
      page={list.page}
      size={list.size}
      onPage={list.setPage}
      onSize={list.setSize}
      columns={columns}
      rowKey={(r) => r.merchantNo}
      actions={actions}
      pageActions={pageActions}
      empty={m.tmEmpty}
    />
  );
}
