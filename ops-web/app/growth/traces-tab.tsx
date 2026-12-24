"use client";

// 归因审计：每条归因链路一行，只查不改。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import type { AttributionTrace } from "@/lib/types";
import { useAttrSourceMap } from "@/components/status";
import { Badge } from "@/components/ui/badge";
import { type Column } from "@/components/ui/data-table";
import { FilterSelect } from "@/components/ui/filter-select";
import { HelpNote } from "@/components/ui/help-note";
import { PagedTable } from "@/components/ui/paged-table";
import { StatusBadge } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import type { GrowthCopy } from "./copy";

export function TracesTab({ c }: { c: GrowthCopy }) {
  const sourceMap = useAttrSourceMap();
  const [keyword, setKeyword] = useState("");
  const [source, setSource] = useState("");
  const [conflictOnly, setConflictOnly] = useState("");
  const [riskyOnly, setRiskyOnly] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const q = { keyword, source, conflictOnly, riskyOnly, page, size };
  const traces = useQuery({ queryKey: ["traces", q], queryFn: () => api.listAttributionTraces(q) });

  const columns: Column<AttributionTrace>[] = [
    { header: c.colTraceNo, cell: (t) => t.traceNo, numeric: true, align: "start" },
    // 昵称后端不下发，回落用户号 —— 空着一列比显示用户号更难查
    { header: c.colUser, cell: (t) => t.userNickname ?? t.userNo },
    { header: c.colSource, cell: (t) => <StatusBadge map={sourceMap} value={t.source} /> },
    { header: c.colSourceRef, cell: (t) => t.sourceRef, className: "whitespace-normal", width: "16rem" },
    { header: c.colAttributedAt, cell: (t) => fmtTime(t.attributedAt) },
    { header: c.colFirstOrder, cell: (t) => t.orderNo ?? <span className="text-muted-foreground">{c.noOrder}</span> },
    {
      header: c.colConflict,
      // B1 的现实场景：同一用户被两个店铺码归因。列表要能直接筛出来，否则这条规则永远停在文档里
      cell: (t) => (t.conflictWith ? <Badge tone="warning">{fill(c.conflictWith, { no: t.conflictWith })}</Badge> : <span className="text-muted-foreground">{c.none}</span>),
    },
    {
      header: c.colRiskFlags,
      cell: (t) =>
        t.riskSignals?.length
          ? <span className="flex flex-wrap gap-1">{t.riskSignals!.map((s) => <Badge key={s} tone="danger">{s}</Badge>)}</span>
          : <span className="text-muted-foreground">{c.none}</span>,
    },
  ];

  return (
    <>
      <HelpNote className="mb-3">
        {c.tracesNotice}
      </HelpNote>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchPlaceholder}>
        <FilterSelect aria-label={c.filterSource} value={source} onChange={(v) => { setSource(v); setPage(1); }} options={sourceMap} allLabel={c.filterSourceAll} />
        <FilterSelect aria-label={c.filterConflict} value={conflictOnly} onChange={(v) => { setConflictOnly(v); setPage(1); }}
          options={[{ value: "1", label: c.filterConflictOnly }]} allLabel={c.filterConflictAll} />
        <FilterSelect aria-label={c.filterRisk} value={riskyOnly} onChange={(v) => { setRiskyOnly(v); setPage(1); }}
          options={[{ value: "1", label: c.filterRiskOnly }]} allLabel={c.filterRiskAll} />
      </Toolbar>
      <PagedTable
        query={traces}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={traces.isLoading}
        columns={columns}
        rowKey={(t) => t.traceNo}
        empty={c.emptyTraces}
      />
    </>
  );
}
