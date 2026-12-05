"use client";

// 渠道账户详情的三块补缺（TDD-支付中心运营页面 §2.12 P6）：恢复审批的执行入口、转移（换主体）、资质版本。
// 都在渠道账户详情里；写操作都要理由，留 near-pay 审计。转移与资质激活由另一人审核，near-pay 侧强制。
import * as React from "react";
import { useQuery } from "@tanstack/react-query";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import type { BadgeTone } from "@/components/ui/badge";
import { Notice } from "@/components/ui/notice";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Skeleton, ErrorState } from "@/components/ui/misc";
import { useConfirm } from "@/components/ui/confirm-dialog";
import type { PayCenterApi } from "@/app/payment-center/_api/api";
import {
  TRANSFER_STATUSES,
  type ChannelAccountDetail, type ChannelAccountTransfer, type Detail, 
} from "@/app/payment-center/_api/types";
import { useCopy, fill } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import { fmtTime } from "@/lib/utils";
import { MiniTable } from "./shared";
import { CHANNEL_ACCOUNT_EXTRAS_COPY, type ChannelAccountExtrasCopy } from "./channel-account-extras-copy";

type Run = <R>(fn: () => Promise<R>, ok?: string) => Promise<R>;
const KEY = "pay-center";
const tr = (m: ChannelAccountExtrasCopy, k: string, fb: string) => (m as Record<string, string>)[k] ?? fb;
const Note = ({ children }: { children: React.ReactNode }) => <p className="txt-caption text-muted-foreground">{children}</p>;

function statusMap(m: ChannelAccountExtrasCopy, values: readonly string[], prefix: string, tones: Record<string, BadgeTone>): StatusMap<string> {
  return Object.fromEntries(values.map((v) => [v, { label: tr(m, `${prefix}${v}`, v), tone: tones[v] ?? "muted" }]));
}

/** near-pay 的 Instant 可能序列化成 ISO 串或毫秒数 */

// ── 1 恢复：提交审批在账户详情，审核待办里通过即落地（v2 简单审批没有「执行」这一步），这里不再单列面板

export function CloseUnavailableNote() {
  const m = useCopy(CHANNEL_ACCOUNT_EXTRAS_COPY);
  return <Note>{m.closeNote}</Note>;
}

// ── 2 转移（换主体） ──────────────────────────────────────────────────────────

export function TransfersPanel({ api, detail, run, changed }: { api: PayCenterApi; detail: Detail<ChannelAccountDetail>; run: Run; changed: () => void }) {
  const m = useCopy(CHANNEL_ACCOUNT_EXTRAS_COPY);
  const allow = useCan();
  const { confirm, dialog } = useConfirm();
  const a = detail.record.account;
  const canRequest = allow("pay:channel-account:transfer");
  const canApprove = allow("pay:channel-account:transfer:approve");
  const [to, setTo] = React.useState("");
  const [evidence, setEvidence] = React.useState("");
  const map = React.useMemo(() => statusMap(m, TRANSFER_STATUSES, "st_", { PENDING_APPROVAL: "warning", APPROVED: "info", EXECUTED: "success", REJECTED: "danger" }), [m]);
  const q = useQuery({
    queryKey: [KEY, "merchants", "channel-account-transfers", api.source, a.payMerchantNo],
    queryFn: () => api.transfers.list({ payMerchantNo: a.payMerchantNo, page: 1, size: 50 }),
  });
  const rows = q.data?.records ?? [];
  const busy = rows.some((t) => t.status === "PENDING_APPROVAL" || t.status === "APPROVED");
  const target = to.trim();
  const valid = !!a.merchantNo && !!target && target !== a.merchantNo && !!evidence.trim() && !busy;
  const refresh = async () => { await q.refetch(); changed(); };

  const create = () => void confirm({
    title: fill(m.transferConfirm, { no: a.payMerchantNo }), desc: fill(m.transferConfirmDesc, { from: a.merchantNo ?? "—", to: target }), requireReason: false, confirmText: m.transferNew,
    action: async () => {
      await run(() => api.transfers.create({ payMerchantNo: a.payMerchantNo, fromMerchantNo: a.merchantNo!, toMerchantNo: target, evidence: evidence.trim(), expectedVersion: detail.version }));
      setTo(""); setEvidence("");
      await refresh();
    },
  });
  /** 通过 / 驳回在审核待办（/approval-requests）；这里只在审批通过后执行，用申请版本 */
  const decide = (t: ChannelAccountTransfer, kind: "execute") => void confirm({
    title: fill(m.executeTitle, { no: t.transferNo }), desc: fill(m.executeDesc, { to: t.toMerchantNo }),
    requireReason: true, confirmText: m.execute,
    action: async (reason) => {
      const fresh = await api.transfers.detail(t.transferNo);
      await run(() => api.transfers[kind](t.transferNo, { expectedVersion: fresh.version, reason }));
      await refresh();
    },
  });

  return (
    <div className="space-y-4">
      <Note>{m.transferIntro}</Note>
      {q.isPending ? <Skeleton className="h-16 w-full" /> : q.error ? <ErrorState error={q.error} onRetry={() => void q.refetch()} /> : (
        <MiniTable<ChannelAccountTransfer> rows={rows} rowKey={(t) => t.transferNo} empty={m.transferEmpty} columns={[
          { header: m.colTransferNo, cell: (t) => t.transferNo },
          { header: m.colFromTo, cell: (t) => `${t.fromMerchantNo} → ${t.toMerchantNo}` },
          { header: m.colStatus, cell: (t) => <StatusBadge value={t.status} map={map} /> },
          { header: m.colEvidence, cell: (t) => <span className="txt-caption">{t.evidence}</span> },
          { header: m.colRequestedBy, cell: (t) => `${t.requestedBy ?? "—"} · ${fmtTime(t.createdAt)}` },
          { header: m.colExecuted, cell: (t) => (t.executedAt ? `${t.executedBy ?? "—"} · ${fmtTime(t.executedAt)}` : "—") },
          { header: "", cell: (t) => canApprove && (
            <div className="flex gap-1">
              {t.status === "APPROVED" && <Button size="sm" onClick={() => decide(t, "execute")}>{m.execute}</Button>}
            </div>
          ) },
        ]} />
      )}
      {canRequest && a.merchantNo ? (
        <section className="space-y-2" aria-label={m.transferNew}>
          <h4 className="txt-label">{m.transferNew}</h4>
          {busy && <Notice tone="warning">{m.transferBusy}</Notice>}
          <div className="grid gap-2 sm:grid-cols-2">
            <Input aria-label={m.toMerchantNo} placeholder={m.toMerchantPh} value={to} onChange={(e) => setTo(e.target.value)} />
            <Input aria-label={m.evidence} placeholder={m.evidencePh} value={evidence} maxLength={500} onChange={(e) => setEvidence(e.target.value)} />
          </div>
          <Button size="sm" variant="outline" disabled={!valid} onClick={create}>{m.transferNew}</Button>
        </section>
      ) : !canRequest && !canApprove ? <Note>{m.noTransferPerm}</Note> : null}
      {dialog}
    </div>
  );
}
