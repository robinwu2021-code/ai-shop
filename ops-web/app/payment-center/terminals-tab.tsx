"use client";

// 支付终端（OP08，near-pay /terminals）：列表 · 查看（状态 + 激活码记录）· 签发激活码（一次性明文）· 撤回激活码 · 挂失（强确认）。
// 后端没有新增、编辑、核验、启停、退役，页面不再提供这些动作。
import * as React from "react";
import { useCopy } from "@/lib/use-copy";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { DetailActions, DetailBody } from "@/components/ui/detail-drawer";
import type { ActionSpec } from "@/components/ui/action-host";
import type { Column } from "@/components/ui/data-table";
import { PayListPage, PayRefCell } from "@/app/payment-center/_kit/pay-kit";
import type { PayCenterApi } from "@/app/payment-center/_api/api";
import {
  ACTIVATION_CODE_STATES, ACTIVATION_STATES, TERMINAL_CONFIG_STATES, TERMINAL_DEVICE_STATUSES, type ActivationCodeRow, type TerminalRow,
} from "@/app/payment-center/_api/types";
import { fmtTime, money } from "@/lib/utils";
import { DetailLoader, useRun, useTabList, usePc } from "./shared";
import { SecretOnce } from "./secret-once";
import { TERMINALS_COPY } from "./terminals-copy";

const NAME = "terminals";

function CodesSection({ api, no, codeMap, m }: { api: PayCenterApi; no: string; codeMap: StatusMap<string>; m: ReturnType<typeof useCopy<typeof TERMINALS_COPY.zh>> }) {
  return (
    <DetailLoader<ActivationCodeRow[]> name="terminal-codes" id={no} load={() => api.terminals.activationCodes(no)}>
      {(rows) => (
        <div className="space-y-2">
          <p className="txt-caption text-muted-foreground">{m.codesNote}</p>
          {rows.length === 0 ? <p className="txt-body text-muted-foreground">{m.codesEmpty}</p> : (
            <table className="w-full txt-body">
              <thead><tr className="text-left text-muted-foreground">
                <th className="py-1 font-normal">{m.codeIssuedBy}</th><th className="font-normal">{m.codeIssuedAt}</th>
                <th className="font-normal">{m.codeExpiresAt}</th><th className="font-normal">{m.codeState}</th>
              </tr></thead>
              <tbody>{rows.map((r) => (
                <tr key={r.credentialNo}>
                  <td className="py-1">{r.issuedBy ?? "—"}</td><td>{fmtTime(r.issuedAt)}</td><td>{fmtTime(r.expiresAt)}</td>
                  <td><StatusBadge value={r.state} map={codeMap} /></td>
                </tr>
              ))}</tbody>
            </table>
          )}
        </div>
      )}
    </DetailLoader>
  );
}

export function TerminalsTab({ header }: { header: React.ReactNode }) {
  const c = usePc();
  const m = useCopy(TERMINALS_COPY);
  const run = useRun(NAME);
  const mapOf = React.useCallback((prefix: string, values: readonly string[], tones: Record<string, "success" | "warning" | "danger" | "muted"> = {}): StatusMap<string> =>
    Object.fromEntries(values.map((v) => [v, { label: (m as unknown as Record<string, string>)[`st_${prefix}_${v}`] ?? v, tone: tones[v] ?? "muted" }])), [m]);
  const cfgMap = React.useMemo(() => mapOf("config", TERMINAL_CONFIG_STATES, { ENABLED: "success", VERIFIED: "info" as "muted", DISABLED: "warning" }), [mapOf]);
  const deviceMap = React.useMemo(() => mapOf("device", TERMINAL_DEVICE_STATUSES, { ACTIVE: "success", LOST: "danger" }), [mapOf]);
  const actMap = React.useMemo(() => mapOf("act", ACTIVATION_STATES, { KEY_BOUND: "success", ISSUED: "warning", REVOKED: "danger" }), [mapOf]);
  const codeMap = React.useMemo(() => mapOf("code", ACTIVATION_CODE_STATES, { PENDING: "warning", CONSUMED: "success", EXPIRED: "muted", REVOKED: "danger" }), [mapOf]);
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
              { title: c.sectionBasic, fields: [
                { label: c.terminalNo, value: <PayRefCell value={r.terminalNo} /> },
                { label: c.terminalName, value: r.name ?? "—" },
                { label: c.merchantNo, value: r.merchantNo },
                { label: c.storeNo, value: r.storeNo },
                { label: c.configStatusLabel, value: <StatusBadge value={r.configStatus} map={cfgMap} /> },
                { label: c.deviceStatusLabel, value: <StatusBadge value={r.deviceStatus} map={deviceMap} /> },
                { label: m.colActivation, value: <StatusBadge value={r.activationState} map={actMap} /> },
                { label: m.fieldActivatedAt, value: fmtTime(r.activatedAt) },
                { label: m.colLastSeen, value: fmtTime(r.lastSeenAt) },
                { label: m.colSn, value: r.sn ?? "—" },
                { label: m.colTid, value: r.tid ?? "—" },
                { label: m.fieldMarket, value: r.market ?? "—" },
                { label: m.fieldAppVersion, value: r.appVersion ?? "—" },
                { label: m.fieldReaderKit, value: r.readerKit ?? "—" },
                { label: c.dailyRefundLimit, value: r.dailyRefundLimitMinor == null ? "—" : money(r.dailyRefundLimitMinor, r.currency ?? undefined) },
              ] },
              { title: m.sectionCodes, content: <CodesSection api={api} no={r.terminalNo} codeMap={codeMap} m={m} /> },
            ]}
            actions={<DetailActions ctx={ctx} keys={["lost", "revoke", "activation"]} />}
          />
        );
      },
    },
    {
      key: "activation", label: m.issue, kind: "drawer", perm: "pay:terminal:manage", title: () => m.issueTitle,
      visible: (r) => r?.configStatus === "ENABLED",
      render: (ctx) => (
        <SecretOnce note={m.issueNote} button={m.issueButton} shownHint={m.issueShown}
          generate={async () => { const issued = await api.terminals.issueActivationCode(ctx.row!.terminalNo); return { secret: issued.activationCode, meta: <span>{fmtTime(issued.expiresAt)}</span> }; }}
          onDone={ctx.back ?? ctx.close} />
      ),
    },
    {
      key: "revoke", label: m.revoke, kind: "confirm", perm: "pay:terminal:manage", visible: (r) => r?.activationState === "ISSUED",
      confirm: () => ({ title: m.revokeTitle, desc: m.revokeDesc }),
      run: (r) => run(() => api.terminals.revokeActivationCodes(r!.terminalNo)),
    },
    {
      key: "lost", label: m.lost, kind: "confirm", perm: "pay:terminal:manage", danger: true, visible: (r) => !!r && r.deviceStatus !== "LOST",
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
    { header: m.colLastSeen, cell: (r) => fmtTime(r.lastSeenAt) },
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
