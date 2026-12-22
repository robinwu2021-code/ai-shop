"use client";

// 分账明细：每一次分账 / 补差指令的结果，只读。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { money } from "@/lib/utils";
import type { SplitLog } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { DataTable, type Column } from "@/components/ui/data-table";
import { IdCell } from "@/components/ui/misc";
import { Toolbar } from "@/components/ui/toolbar";
import type { FinanceCopy } from "./copy";

export function SplitTab({ c }: { c: FinanceCopy }) {
  const [keyword, setKeyword] = useState("");
  const splitQ = { settleNo: keyword || undefined };
  const splits = useQuery({ queryKey: ["splits", splitQ], queryFn: () => api.listSplitRecords(splitQ) });

  const columns: Column<SplitLog>[] = [
    { header: c.colSettleNo, cell: (r) => <IdCell value={r.documentNo ?? ""} />, numeric: true, align: "start" },
    { header: c.colOrder, cell: (r) => r.subOrderNo, numeric: true, align: "start" },
    {
      header: c.colAction,
      // 补差与分账方向相反：补差往二级商户里放钱，分账从里面拿平台应收
      cell: (r) => <Badge tone={r.splitAction.startsWith("SUBSIDY") ? "info" : "muted"}>{r.splitAction}</Badge>,
    },
    { header: c.colGrossAmount, cell: (r) => money(r.amountMinor), numeric: true },
    {
      header: c.colResult,
      cell: (r) => (r.result === "SUCCESS"
        ? <Badge tone="success">{c.resultOk}</Badge>
        : <Badge tone="danger">{c.resultFail}</Badge>),
    },
    // 失败原因是这张表存在的意义 —— 「为什么这单没分成」的答案就在这一列
    { header: c.colMessage, cell: (r) => r.message ?? "—" },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={setKeyword} searchPlaceholder={c.searchSplit} />
      <DataTable
        columns={columns} rows={splits.data?.records ?? []} loading={splits.isLoading}
        error={splits.error} onRetry={() => splits.refetch()}
        rowKey={(r) => r.requestNo}
        empty={c.emptySplit}
      />
    </>
  );
}
