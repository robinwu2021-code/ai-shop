"use client";

// 结算分账：结算单列表，只读。它是「按商家拆单 + 分账」链路的收口 ——
// 把商家的报备状态、自提点的服务费率、订单的流量来源、售后的回退标记这四个
// **已存在的字段**接起来。不接上，前面几个域的那些字段就是死的。
import { percentOfBp } from "@ai-shop/core/money";
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { money } from "@/lib/utils";
import type { Settlement, TrafficSource } from "@/lib/types";
import { SettleStatusBadge, useSettleStatusMap, useTrafficSourceMap } from "@/components/status";
import { Badge } from "@/components/ui/badge";
import { DataTable, type Column } from "@/components/ui/data-table";
import { FilterSelect } from "@/components/ui/filter-select";
import { HelpNote } from "@/components/ui/help-note";
import { StatRow, StatCard, IdCell } from "@/components/ui/misc";
import { StatusBadge } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import type { FinanceCopy } from "./copy";

/** 费率以万分比存，展示成百分比 —— 财务说的是「5%」不是「500 个万分点」。 */
const pct = percentOfBp;

export function SettlementTab({ c }: { c: FinanceCopy }) {
  const [keyword, setKeyword] = useState("");
  const [status, setStatus] = useState("");
  const settleStatusMap = useSettleStatusMap();
  const trafficMap = useTrafficSourceMap();

  // 后端这两个查询不分页：结算单按子单一张，量大但筛选维度窄，
  // 先给筛选、分页等有量之后再说 —— 造一个假的分页壳比没有分页更误导
  const documentSearch = /^STS[0-9]{14,}$/.test(keyword.trim());
  const settleQ = { status: status || undefined, merchantNo: documentSearch ? undefined : keyword || undefined };
  const settlements = useQuery({ queryKey: ["settlements", settleQ], queryFn: () => api.listSettlements(settleQ) });

  const columns: Column<Settlement>[] = [
    { header: c.colSettleNo, cell: (s) => <IdCell value={s.documentNo ?? ""} />, numeric: true, align: "start" },
    { header: c.colOrder, cell: (s) => <IdCell value={s.subOrderNo} />, numeric: true, align: "start" },
    { header: c.colMerchant, cell: (s) => s.merchantNo },
    {
      header: c.colMode,
      // 两条轨道的状态含义完全不同，不标出模式就看不懂状态
      cell: (s) => (s.businessMode === "SELF_OPERATED"
        ? <Badge tone="warning">{c.modeSelfOperated}</Badge>
        : <Badge tone="success">{c.modeThirdParty}</Badge>),
    },
    {
      header: c.colTraffic,
      // R16：自带客流零佣金。列表里必须能看出「这单为什么不抽佣」
      cell: (s) => <StatusBadge map={trafficMap} value={s.trafficSource as TrafficSource} />,
    },
    { header: c.colFeeRate, cell: (s) => pct(s.commissionRate), numeric: true },
    { header: c.colGross, cell: (s) => money(s.grossMinor), numeric: true },
    { header: c.colPlatformFee, cell: (s) => money(s.commissionMinor), numeric: true },
    { header: c.colServiceFee, cell: (s) => money(s.serviceFeeMinor), numeric: true },
    {
      header: c.colFreight,
      /*
       * **同样是 ¥0，三件事**：非快递单（这一列该空着）、商家自寄（平台没垫钱）、
       * 平台代寄但还没称重回传（要扣，数还没回来）。
       * 只打金额的话运营看到的是同一格，而这三种的处理完全不同 ——
       * 第三种是要去催快递100 回传的，前两种不用管。
       */
      cell: (s) =>
        !s.freightShipMode ? (
          "—"
        ) : s.freightShipMode === "MERCHANT_SELF" ? (
          <Badge tone="muted">{c.freightSelf}</Badge>
        ) : s.freightCostMinor > 0 ? (
          money(s.freightCostMinor)
        ) : (
          <Badge tone="warning">{c.freightPending}</Badge>
        ),
      numeric: true,
    },
    { header: c.colNet, cell: (s) => money(s.netMinor), numeric: true },
    {
      header: c.colPayMerchant,
      // 空 = 生成时进件还没走完。钱是欠着的，不是不存在 —— 这一列让人看得见欠在哪
      cell: (s) => s.payMerchantNo ?? <Badge tone="warning">{c.noPayAccount}</Badge>,
    },
    { header: c.colStatus, cell: (s) => <SettleStatusBadge value={s.status} /> },
  ];

  const rows: Settlement[] = settlements.data?.records ?? [];
  /** 「还没到商家手上的钱」：分账未完成 + 自营未付款，两条轨道的未结都算进来。 */
  const settled = new Set(["SPLIT", "PAID", "REVERSED"]);
  const pendingAmount = rows.filter((s) => !settled.has(s.status)).reduce((n, s) => n + s.netMinor, 0);

  return (
    <>
      <StatRow>
        <StatCard label={c.kpiPending} value={money(pendingAmount)} sub={c.kpiPendingSub} />
        <StatCard label={c.kpiPageCount} value={rows.length} />
        <StatCard
          label={c.kpiMaxed}
          // 转人工的单：它们不会自己好，必须有人去看
          value={rows.filter((s) => s.status === "MANUAL").length}
          sub={c.kpiMaxedSub}
          tone={rows.some((s) => s.status === "MANUAL") ? "down" : undefined}
        />
      </StatRow>
      <HelpNote className="mb-3">
        {c.settleNotice}
      </HelpNote>
      <Toolbar search={keyword} onSearch={(v) => setKeyword(v)} searchPlaceholder={c.searchSettle}>
        <FilterSelect aria-label={c.filterStatus} value={status} onChange={(v) => setStatus(v)} options={settleStatusMap} allLabel={c.filterStatusAll} />
      </Toolbar>
      <DataTable
        columns={columns} rows={(settlements.data?.records ?? []).filter((row) => !documentSearch || row.documentNo === keyword.trim())} loading={settlements.isLoading}
        error={settlements.error} onRetry={() => settlements.refetch()}
        rowKey={(s) => s.settleNo}
        empty={c.emptySettle}
      />
    </>
  );
}
