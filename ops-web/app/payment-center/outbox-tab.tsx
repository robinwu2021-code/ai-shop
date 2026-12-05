"use client";

// 结果推送放弃事件（near-pay /outbox-events）：成功推送连续失败到上限后停在这里；确认下游恢复后重投（必填原因）。
import * as React from "react";
import { useCopy } from "@/lib/use-copy";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { FilterSelect } from "@/components/ui/filter-select";
import { DetailActions, DetailBody } from "@/components/ui/detail-drawer";
import type { ActionSpec } from "@/components/ui/action-host";
import type { Column } from "@/components/ui/data-table";
import { PayListPage, PayRefCell } from "@/app/payment-center/_kit/pay-kit";
import { OUTBOX_STATES, type OutboxStuckRow } from "@/app/payment-center/_api/types";
import { fmtTime } from "@/lib/utils";
import { useRun, useTabList, usePc } from "./shared";
import { P13_COPY } from "./p13-copy";

const NAME = "outbox-events";
/** 结果事件的投递目标（near-pay OutboxSink 目标码） */
const DESTINATIONS = ["MALL", "MERCHANT_COLLECTION", "TERMINAL", "SETTLE"] as const;

export function OutboxTab({ header }: { header: React.ReactNode }) {
  const c = usePc();
  const m = useCopy(P13_COPY);
  const run = useRun(NAME);
  const stateMap = React.useMemo<StatusMap<string>>(() => Object.fromEntries(OUTBOX_STATES.map((v) => [v,
    { label: (m as unknown as Record<string, string>)[`st_ob_${v}`] ?? v, tone: v === "GIVEN_UP" ? "danger" : "warning" }])), [m]);
  const destMap = React.useMemo<StatusMap<string>>(() => Object.fromEntries(DESTINATIONS.map((v) => [v, { label: v, tone: "muted" as const }])), []);
  const list = useTabList<OutboxStuckRow, { destination: string }>(NAME, { destination: "" }, async (api, q) => {
    const all = await api.outbox.list({ destination: q.destination as string | undefined, size: 200 });
    const kw = String(q.keyword ?? "").trim().toLowerCase();
    const hit = kw ? all.filter((r) => r.eventNo.toLowerCase().includes(kw) || r.aggregateNo.toLowerCase().includes(kw)) : all;
    const page = Number(q.page), size = Number(q.size);
    return { records: hit.slice((page - 1) * size, page * size), total: hit.length };
  });
  const { api } = list;

  const actions: ActionSpec<OutboxStuckRow>[] = [
    {
      key: "view", label: c.view, kind: "drawer", width: "w-[560px]", title: () => m.obDetailTitle,
      render: (ctx) => {
        const r = ctx.row!;
        return (
          <DetailBody
            sections={[{ title: c.sectionBasic, fields: [
              { label: m.obEventNo, value: <PayRefCell value={r.eventNo} /> },
              { label: c.colStatus, value: <StatusBadge value={r.state} map={stateMap} /> },
              { label: m.obDestination, value: r.destination },
              { label: m.obEventType, value: r.eventType },
              { label: m.obAggregate, value: r.aggregateNo },
              { label: m.obAttempt, value: String(r.attempt) },
              { label: m.obResponse, value: r.responseCode ?? "—" },
              { label: m.obLastAt, value: fmtTime(r.lastAt) },
            ] }]}
            actions={<DetailActions ctx={ctx} keys={["retry"]} />}
          />
        );
      },
    },
    {
      key: "retry", label: m.obRetry, kind: "dialog", perm: "pay:outbox:retry",
      confirm: () => ({ title: m.obRetryTitle, desc: m.obRetryDesc, reasonHint: c.reasonHint }),
      run: (r, reason) => run(() => api.outbox.retry(r!.eventNo, reason)),
    },
  ];

  const columns: Column<OutboxStuckRow>[] = [
    { header: m.obEventNo, cell: (r) => <PayRefCell value={r.eventNo} /> },
    { header: m.obDestination, cell: (r) => r.destination },
    { header: m.obEventType, cell: (r) => r.eventType },
    { header: m.obAggregate, cell: (r) => r.aggregateNo },
    { header: c.colStatus, cell: (r) => <StatusBadge value={r.state} map={stateMap} /> },
    { header: m.obAttempt, numeric: true, cell: (r) => r.attempt },
    { header: m.obResponse, cell: (r) => r.responseCode ?? "—" },
    { header: m.obLastAt, cell: (r) => fmtTime(r.lastAt) },
  ];

  return (
    <PayListPage<OutboxStuckRow>
      header={header}
      help={m.obDesc}
      search={list.keyword}
      onSearch={list.setKeyword}
      filters={<FilterSelect value={list.filters.destination} onChange={(v) => list.setFilter("destination", v)} options={destMap} allLabel={m.obFilterAll} />}
      query={list.query}
      page={list.page}
      size={list.size}
      onPage={list.setPage}
      onSize={list.setSize}
      columns={columns}
      rowKey={(r) => r.eventNo}
      actions={actions}
      empty={m.obEmpty}
    />
  );
}
