"use client";

// 支付设置 › 渠道适配器（near-pay GET /adapters，只读；查看抽屉列全部能力）：内置适配器与它声明的能力。渠道、产品配置要落在这些能力内，否则启动检查不通过。
import * as React from "react";
import type { Column } from "@/components/ui/data-table";
import type { ActionSpec } from "@/components/ui/action-host";
import { DetailBody } from "@/components/ui/detail-drawer";
import { PayListPage } from "@/app/payment-center/_kit/pay-kit";
import type { AdapterRow } from "@/app/payment-center/_api/types";
import { useCopy } from "@/lib/use-copy";
import { joinCsv, usePc, useTabList } from "./shared";
import { MENU_V2_COPY } from "./menu-v2-copy";

const NAME = "adapters";

export function AdaptersTab({ header }: { header: React.ReactNode }) {
  const c = usePc();
  const m = useCopy(MENU_V2_COPY);
  const list = useTabList<AdapterRow, Record<string, never>>(NAME, {}, async (api) => {
    const rows = await api.channels.adapters();
    return { records: rows, total: rows.length };
  });
  const actions: ActionSpec<AdapterRow>[] = [{
    key: "view", label: c.view, kind: "drawer", width: "w-[560px]", title: (r) => r?.adapterCode ?? "",
    render: (ctx) => {
      const a = ctx.row!;
      return <DetailBody sections={[{ title: c.sectionBasic, fields: [
        { label: m.adCode, value: a.adapterCode },
        { label: m.adType, value: a.channelType },
        { label: m.adOperations, value: joinCsv(a.operations) || "—", full: true },
        { label: m.adAccountModes, value: joinCsv(a.accountModes) || "—", full: true },
        { label: m.adMethods, value: joinCsv(a.channelMethods) || "—", full: true },
        { label: m.adTradeModes, value: joinCsv(a.tradeModes) || "—", full: true },
      ] }]} />;
    },
  }];
  const columns: Column<AdapterRow>[] = [
    { header: m.adCode, cell: (r) => r.adapterCode },
    { header: m.adType, cell: (r) => r.channelType },
    { header: m.adOperations, cell: (r) => joinCsv(r.operations) },
    { header: m.adAccountModes, cell: (r) => joinCsv(r.accountModes) },
    { header: m.adMethods, cell: (r) => joinCsv(r.channelMethods) },
    { header: m.adTradeModes, cell: (r) => joinCsv(r.tradeModes) },
  ];
  return (
    <PayListPage<AdapterRow>
      header={header}
      help={m.adDesc}
      query={list.query}
      page={list.page}
      size={list.size}
      onPage={list.setPage}
      onSize={list.setSize}
      columns={columns}
      rowKey={(r) => r.adapterCode}
      actions={actions}
      empty={m.adEmpty}
    />
  );
}
