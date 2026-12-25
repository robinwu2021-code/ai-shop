"use client";

// 支付终端（near-pay /terminals）：列表 · 查看 · 挂失（强确认）。从支付门店登记，解绑对应退役。
import * as React from "react";
import { useCopy } from "@/lib/use-copy";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { DetailActions, DetailBody } from "@/components/ui/detail-drawer";
import type { ActionSpec } from "@/components/ui/action-host";
import type { Column } from "@/components/ui/data-table";
import { PayListPage, PayRefCell } from "@/app/payment-center/_kit/pay-kit";
import {
  ACTIVATION_STATES, TERMINAL_CONFIG_STATES, TERMINAL_DEVICE_STATUSES, type TerminalRow,
} from "@/app/payment-center/_api/types";
import { money, fmtMarketTime } from "@/lib/utils";
import { usePayCenterApi, DetailLoader, useRun, useTabList, usePc } from "./shared";
import { TERMINALS_COPY } from "./terminals-copy";

import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { useCan } from "@/lib/use-can";
import { canClosePayment, type OpenItem } from "./p3-binding";

const NAME = "terminals";

export function TerminalsTab({ header }: { header: React.ReactNode }) {
  const c = usePc();
  const m = useCopy(TERMINALS_COPY);
  const run = useRun(NAME);
  const mapOf = React.useCallback((prefix: string, values: readonly string[], tones: Record<string, "success" | "warning" | "danger" | "muted"> = {}): StatusMap<string> =>
    Object.fromEntries(values.map((v) => [v, { label: (m as unknown as Record<string, string>)[`st_${prefix}_${v}`] ?? v, tone: tones[v] ?? "muted" }])), [m]);
  const cfgMap = React.useMemo(() => mapOf("config", TERMINAL_CONFIG_STATES, { ENABLED: "success", VERIFIED: "info" as "muted", DISABLED: "warning" }), [mapOf]);
  const deviceMap = React.useMemo(() => mapOf("device", TERMINAL_DEVICE_STATUSES, { ACTIVE: "success", LOST: "danger" }), [mapOf]);
  const actMap = React.useMemo(() => mapOf("act", ACTIVATION_STATES, { KEY_BOUND: "success", ISSUED: "warning", REVOKED: "danger" }), [mapOf]);
  const list = useTabList<TerminalRow, Record<string, never>>(NAME, {}, (api, q) => api.terminals.list(q));
  const { api } = list;

  const actions: ActionSpec<TerminalRow>[] = [
    {
      key: "view", label: c.view, kind: "drawer", width: "w-[760px]", title: () => c.terminalDetailTitle,
      render: (ctx) => {
        const r = ctx.row!;
        return (
          <DetailBody
            sections={[
              { title: m.checks, content: (
                <DetailLoader name="terminals" id={`preflight:${r.terminalNo}`}
                  load={() => Promise.all([api.terminals.configs(r.terminalNo), api.terminals.openWork(r.terminalNo)])}>
                  {([configs, work]) => {
                    const active = configs.find(x => x.status === "ACTIVE");
                    return <div className="space-y-2 txt-body">
                      <div>{m.environment} · <strong>{typeof active?.testMode !== "boolean" ? "—" : active.testMode ? m.test : m.live}</strong></div>
                      <div>{m.work} · {work.length ? m.hold : m.clear}</div>
                      {work.map(w => <div key={w.kind + w.no}>
                        {w.kind === "ORDER" ? m.payment : w.kind === "REFUND" ? m.refund : w.kind} · {w.no} · {w.status} <ClosePayment row={r} item={w} />
                      </div>)}
                    </div>;
                  }}
                </DetailLoader>
              ) },
              { title: c.sectionBasic, fields: [
                { label: c.terminalNo, value: <PayRefCell value={r.terminalNo} /> },
                { label: c.terminalName, value: r.name ?? "—" },
                { label: c.merchantNo, value: r.merchantNo },
                { label: c.storeNo, value: r.storeNo },
                { label: c.configStatusLabel, value: <StatusBadge value={r.configStatus} map={cfgMap} /> },
                { label: c.deviceStatusLabel, value: <StatusBadge value={r.deviceStatus} map={deviceMap} /> },
                { label: m.colActivation, value: <StatusBadge value={r.activationState} map={actMap} /> },
                { label: m.fieldActivatedAt, value: fmtMarketTime(r.activatedAt, r.market) },
                { label: m.colLastSeen, value: fmtMarketTime(r.lastSeenAt, r.market) },
                { label: m.colSn, value: r.sn ?? "—" },
                { label: m.colTid, value: r.tid ?? "—" },
                { label: m.fieldMarket, value: r.market ?? "—" },
                { label: m.fieldAppVersion, value: r.appVersion ?? "—" },
                { label: m.fieldReaderKit, value: r.readerKit ?? "—" },
                { label: c.dailyRefundLimit, value: r.dailyRefundLimitMinor == null ? "—" : money(r.dailyRefundLimitMinor, r.currency ?? undefined) },
              ] },
            ]}
            actions={<DetailActions ctx={ctx} keys={["retire", "lost"]} />}
          />
        );
      },
    },
    {
      key: "retire", label: m.retire, kind: "dialog", perm: "pay:terminal:manage", danger: true,
      visible: r => !!r && api.source === "http" && r.configStatus !== "RETIRED" && r.deviceStatus !== "LOST",
      confirm: r => ({ title: m.retireTitle, desc: [r?.storeNo, r?.sn, r?.terminalNo, m.retireInfo].join(" · "), danger: true, requireText: r?.terminalNo }),
      run: (r, reason) => run(async () => {
        if ((await api.terminals.openWork(r!.terminalNo)).length) throw new Error(m.hold);
        return api.terminals.retire(r!.terminalNo, reason.trim());
      }),
    },
    {
      key: "lost", label: m.lost, kind: "confirm", perm: "pay:terminal:manage", danger: true, visible: (r) => !!r && r.configStatus !== "RETIRED" && r.deviceStatus !== "LOST",
      confirm: (r) => ({ title: m.lostTitle, desc: m.lostDesc, danger: true, requireText: r?.terminalNo }),
      run: (r) => run(() => api.terminals.reportLost(r!.terminalNo)),
    },
  ];

  const columns: Column<TerminalRow>[] = [
    { header: c.terminalNo, cell: (r) => <PayRefCell value={r.terminalNo} /> },
    { header: c.terminalName, cell: (r) => r.name ?? "—" },
    { header: c.storeNo, cell: (r) => r.storeNo },
    { header: m.colSn, cell: (r) => r.sn ?? "—" },
    { header: c.configStatusLabel, cell: (r) => <StatusBadge value={r.configStatus} map={cfgMap} /> },
    { header: c.deviceStatusLabel, cell: (r) => <StatusBadge value={r.deviceStatus} map={deviceMap} /> },
    { header: m.colActivation, cell: (r) => <StatusBadge value={r.activationState} map={actMap} /> },
    { header: m.colLastSeen, cell: (r) => fmtMarketTime(r.lastSeenAt, r.market) },
  ];

  return (
    <PayListPage<TerminalRow>
      header={header}
      help={m.desc}
      query={list.query}
      page={list.page}
      size={list.size}
      onPage={list.setPage}
      onSize={list.setSize}
      columns={columns}
      rowKey={(r) => r.terminalNo}
      actions={actions}
      resolve={(id) => api.terminals.detail(id)}
      empty={m.empty}
    />
  );
}

function ClosePayment({ row, item }: { row: TerminalRow; item: OpenItem }) {
  const { confirm, dialog } = useConfirm();
  const m = useCopy(TERMINALS_COPY);
  const api = usePayCenterApi();
  const run = useRun(NAME);
  const allow = useCan();
  if (!canClosePayment(item)) return <span>{m.noClose}</span>;
  if (!allow("pay:terminal:manage") || api.source !== "http") return null;
  return <>
    <Button size="sm" variant="ghost" onClick={() => void confirm({
      title: m.closePay, desc: [row.storeNo, row.terminalNo, item.no, m.closeHint].join(" · "),
      danger: true, requireReason: true, requireText: item.no,
      action: reason => run(async () => {
        const latest = await api.terminals.openWork(row.terminalNo);
        if (!latest.some(w => w.no === item.no && canClosePayment(w))) throw new Error(m.noClose);
        return api.terminals.closePayment(row.terminalNo, item.no, reason.trim());
      }),
    })}>{m.closePay}</Button>
    {dialog}
  </>;
}
