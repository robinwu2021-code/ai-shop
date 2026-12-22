"use client";

// 风险事件。三类事件同表用 type 区分：结构一致，
// 拆三张表会让「这个用户同时命中几类」看不出来 —— 而那恰恰最该优先处理。
//
// 事件的证据 refs 指向归因链路号（/growth?tab=traces），点过去能看「人是怎么进来的」。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { PAGE_SIZE } from "@/lib/constants";
import { fmtTime } from "@/lib/utils";
import { notify } from "@/lib/notify";
import type { RiskEvent } from "@/lib/types";
import { RiskStatusBadge, useRiskStatusMap, useRiskTypeMap } from "@/components/status";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { type Column } from "@/components/ui/data-table";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Drawer, Field } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { HelpNote } from "@/components/ui/help-note";
import { StatRow, StatCard } from "@/components/ui/misc";
import { StatusBadge } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { PagedTable } from "@/components/ui/paged-table";
import { subjectLabels } from "./subject";
import type { RiskCopy } from "./copy";

export function EventTab({ c, canHandle }: { c: RiskCopy; canHandle: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const subjectLabel = subjectLabels(c);
  const typeMap = useRiskTypeMap();
  const statusMap = useRiskStatusMap();
  const { page, setPage, size, setSize } = usePaging();
  const [keyword, setKeyword] = useState("");
  const [type, setType] = useState("");
  const [status, setStatus] = useState("");
  const [current, setCurrent] = useState<RiskEvent | null>(null);

  const eventQ = { keyword, type, status, page, size };
  const events = useQuery({ queryKey: ["risk-events", eventQ], queryFn: () => api.listRiskEvents(eventQ) });
  // 只读黑名单页签留下的缓存，不为这个数发请求（一直如此：没打开过那一页就显示「—」）
  const blackQ = { keyword: "", subjectType: "", activeOnly: "", page: 1, size: PAGE_SIZE };
  const blacks = useQuery({ queryKey: ["blacklists", blackQ], queryFn: () => api.listBlacklists(blackQ), enabled: false });

  const invalidate = () => {
    qc.invalidateQueries({ queryKey: ["risk-events"] });
    qc.invalidateQueries({ queryKey: ["blacklists"] });
    qc.invalidateQueries({ queryKey: ["risk-rules"] });
  };
  const decide = useMutation({
    mutationFn: (v: { eventNo: string; confirmed: boolean; verdict: string }) => api.decideRiskEvent(v.eventNo, v.confirmed, v.verdict),
    onSuccess: (e) => {
      invalidate(); setCurrent(null);
      notify.success(e.status === "CONFIRMED" ? c.toastConfirmed : c.toastDismissed);
    },
  });
  // 确认与排除都要写依据，各是一个确认框
  const ask = (e: RiskEvent, confirmed: boolean) => confirm({
    title: confirmed ? c.btnConfirmRisk : c.btnDismiss, desc: `${e.eventNo} · ${e.subject}`,
    danger: confirmed, confirmText: confirmed ? c.btnConfirmRisk : c.btnDismiss,
    requireReason: true, reasonHint: c.verdictPlaceholder,
    action: (verdict) => decide.mutateAsync({ eventNo: e.eventNo, confirmed, verdict }),
  });
  const canDecide = (e: RiskEvent) => e.status === "PENDING" && canHandle;

  const columns: Column<RiskEvent>[] = [
    { header: c.colEventNo, cell: (e) => e.eventNo, numeric: true, align: "start" },
    { header: c.colType, cell: (e) => <StatusBadge map={typeMap} value={e.type} /> },
    { header: c.colSubject, cell: (e) => fill(c.subjectText, { kind: subjectLabel[e.subjectType], id: e.subject }) },
    {
      header: c.colSignals,
      width: "24rem",
      className: "whitespace-normal",
      // 不给分值：分值口径要等有真实样本后由风控定，编一个看起来很准的分数只会让人照着它做决定
      cell: (e) => (
        <span className="flex flex-wrap gap-1">
          {e.signals.map((s) => <Badge key={s} tone="warning">{s}</Badge>)}
        </span>
      ),
    },
    { header: c.colFoundAt, cell: (e) => fmtTime(e.createdAt) },
    { header: c.colStatus, cell: (e) => <RiskStatusBadge value={e.status} /> },
    {
      header: c.colActions,
      cell: (e) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setCurrent(e)}>{c.actionView}</Button>
          {canDecide(e) && <Button size="sm" variant="ghost" onClick={() => void ask(e, false)}>{c.btnDismiss}</Button>}
          <RowActions actions={[canDecide(e) && { label: c.btnConfirmRisk, danger: true, onSelect: () => void ask(e, true) }]} />
        </div>
      ),
    },
  ];

  const rows = events.data?.records ?? [];
  const openCount = rows.filter((e) => e.status === "PENDING").length;

  return (
    <>
      <StatRow>
        <StatCard label={c.kpiOpen} value={openCount} sub={openCount > 0 ? c.kpiOpenSub : c.kpiOpenNone} tone={openCount > 0 ? "down" : undefined} />
        <StatCard label={c.kpiPageCount} value={rows.length} />
        <StatCard label={c.kpiActiveBlack} value={blacks.data?.total ?? "—"} />
      </StatRow>
      <HelpNote className="mb-3">
        {c.eventsNotice}
      </HelpNote>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchEvents}>
        <FilterSelect aria-label={c.filterType} value={type} onChange={(v) => { setType(v); setPage(1); }} options={typeMap} allLabel={c.filterTypeAll} />
        <FilterSelect aria-label={c.filterStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }} options={statusMap} allLabel={c.filterStatusAll} />
      </Toolbar>
      <PagedTable
        query={events}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={events.isLoading}
        columns={columns}
        rowKey={(e) => e.eventNo}
        empty={c.emptyEvents}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current ? `${current.eventNo} · ${current.subject}` : ""}
        desc={current ? subjectLabel[current.subjectType] : undefined}
        width="w-[560px]"
        footer={current && canDecide(current) ? (
          <>
            <Button variant="outline" onClick={() => void ask(current, false)}>{c.btnDismiss}</Button>
            <Button onClick={() => void ask(current, true)}>{c.btnConfirmRisk}</Button>
          </>
        ) : null}
      >
        {current && (
          <div>
            <Field label={c.colType}><StatusBadge map={typeMap} value={current.type} /></Field>
            <Field label={c.fieldSignals}>
              <ul className="list-inside list-disc space-y-1">
                {current.signals.map((s) => <li key={s}>{s}</li>)}
              </ul>
            </Field>
            <Field label={c.fieldEvidence}>
              {current.refs.length ? (
                <div className="space-y-1">
                  {current.refs.map((r) => (
                    <div key={r}>
                      <code className="txt-caption">{r}</code>
                      {/* 归因链路号能跳过去看「人是怎么进来的」—— 异常裂变的判断就靠它 */}
                      {r.startsWith("AT") && (
                        <a className="focus-ring ms-2 text-[var(--primary)] underline" href={`/growth?tab=traces&keyword=${r}`}>
                          {c.linkTrace}
                        </a>
                      )}
                    </div>
                  ))}
                </div>
              ) : c.none}
            </Field>
            {current.verdict && <Field label={c.fieldVerdict}>{current.verdict}</Field>}
          </div>
        )}
      </Drawer>
      {dialog}
    </>
  );
}
