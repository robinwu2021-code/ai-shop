"use client";

// 门店详情的补缺（TDD-支付中心运营页面 §2.13 P7）：支付方式、同步事件。收款码 /stores/{no}/qr-codes 在 near-pay v2 没有接口，已下架（2026-12-05）。
// 支付方式的保存走门店收款策略的版本与资格校验，near-pay 侧强制。
import * as React from "react";
import { useQuery } from "@tanstack/react-query";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Switch } from "@/components/ui/switch";
import { Skeleton, ErrorState } from "@/components/ui/misc";
import { useConfirm } from "@/components/ui/confirm-dialog";
import type { PayCenterApi } from "@/app/payment-center/_api/api";
import {
  type MethodChoice, type StoreMethodItem, type StoreMethodSave, type StoreMethodView, type StoreSyncEvent,
} from "@/app/payment-center/_api/types";
import { useCopy, fill } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import { fmtTime } from "@/lib/utils";
import { MiniTable } from "./shared";
import { STORE_EXTRAS_COPY, type StoreExtrasCopy } from "./store-extras-copy";

type Run = <R>(fn: () => Promise<R>, ok?: string) => Promise<R>;
const KEY = "pay-center";
const tr = (m: StoreExtrasCopy, k: string, fb: string) => (m as Record<string, string>)[k] ?? fb;
const Note = ({ children }: { children: React.ReactNode }) => <p className="txt-caption text-muted-foreground">{children}</p>;
const key = (c: MethodChoice) => `${c.paymentMethodCode}|${c.test ? 1 : 0}`;

// ── 1 收款码 ─────────────────────────────────────────────────────────────────

/** 元 → 最小单位；留空交给 near-pay 用默认 */

export function buildMethodSave(view: StoreMethodView, on: ReadonlySet<string>): StoreMethodSave {
  const editable = view.items.filter((i) => i.editable);
  const enabled = editable.filter((i) => on.has(key(i.choice))).map((i) => i.choice);
  const all = enabled.length === editable.length;
  return { expectedVersion: view.version, eligibilityRevision: view.eligibilityRevision, mode: all ? "INHERIT" : "OVERRIDE", enabledMethods: all ? [] : enabled };
}

export function initialOn(view: StoreMethodView): Set<string> {
  return new Set(view.items.filter((i) => i.editable && i.configuredEnabled).map((i) => key(i.choice)));
}

export function StoreMethods({ api, storeNo, hasMerchant, run }: { api: PayCenterApi; storeNo: string; hasMerchant: boolean; run: Run }) {
  const m = useCopy(STORE_EXTRAS_COPY);
  const allow = useCan();
  const canManage = allow("pay:collection-policy:manage");
  const { confirm, dialog } = useConfirm();
  const q = useQuery({ queryKey: [KEY, "stores", "methods", api.source, storeNo], queryFn: () => api.stores.methods(storeNo), enabled: hasMerchant });
  const names = useQuery({ queryKey: [KEY, "payment-methods", api.source], queryFn: () => api.products.paymentMethods(), staleTime: 10 * 60_000, retry: false });
  const [on, setOn] = React.useState<Set<string> | null>(null);
  React.useEffect(() => { if (q.data) setOn(initialOn(q.data)); }, [q.data]);
  if (!hasMerchant) return <Note>{m.qrNoMerchant}</Note>;
  // 先看失败：失败时 on 一直是 null，放在骨架后面就永远轮不到
  if (q.error) return <ErrorState error={q.error} onRetry={() => void q.refetch()} />;
  if (q.isPending || !on) return <Skeleton className="h-16 w-full" />;
  const view = q.data;
  const nameOf = (code: string) => names.data?.find((n) => n.code === code)?.name ?? code;
  const save = buildMethodSave(view, on);
  const changed = [...initialOn(view)].sort().join() !== [...on].sort().join();
  const toggle = (i: StoreMethodItem, v: boolean) => setOn((prev) => { const next = new Set(prev); if (v) next.add(key(i.choice)); else next.delete(key(i.choice)); return next; });
  const submit = () => void confirm({
    title: m.methodsSaveTitle, desc: fill(m.methodsSaveDesc, { mode: save.mode === "INHERIT" ? m.modeInherit : m.modeOverride }), confirmText: m.methodsSave,
    action: async () => { await run(() => api.stores.saveMethods(storeNo, save)); await q.refetch(); },
  });

  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center gap-2">
        <Badge>{view.mode === "INHERIT" ? m.modeInherit : m.modeOverride}</Badge>
        <Note>{m.methodsIntro}</Note>
      </div>
      <MiniTable<StoreMethodItem> rows={view.items} rowKey={(i) => key(i.choice)} empty={m.methodsEmpty} columns={[
        { header: m.colMethod, cell: (i) => (
          <span className="flex items-center gap-1">{nameOf(i.choice.paymentMethodCode)}{i.choice.test && <Badge tone="warning">{m.testTag}</Badge>}</span>
        ) },
        { header: m.colEnabled, cell: (i) => (canManage && i.editable
          ? <Switch aria-label={nameOf(i.choice.paymentMethodCode)} checked={on.has(key(i.choice))} onChange={(v) => toggle(i, v)} />
          : (i.configuredEnabled ? m.yes : m.no)) },
        { header: m.colEffective, cell: (i) => (i.effectiveEnabled ? m.yes : m.no) },
        { header: m.colChannels, cell: (i) => <span className="txt-caption">{[...i.channelCodes, ...i.productCodes].join(" · ") || "—"}</span> },
        { header: m.colBlocked, cell: (i) => (i.blockedReason ? tr(m, `blocked_${i.blockedReason}`, i.blockedReason) : "—") },
      ]} />
      {canManage && view.items.some((i) => i.editable) && (
        <div className="flex flex-wrap items-center gap-2">
          <Button size="sm" disabled={!changed} onClick={submit}>{m.methodsSave}</Button>
          <Button size="sm" variant="ghost" onClick={() => setOn(new Set(view.items.filter((i) => i.editable).map((i) => key(i.choice))))}>{m.methodsReset}</Button>
          {changed && <span className="txt-caption text-warning-ink">{m.methodsChanged}</span>}
        </div>
      )}
      {dialog}
    </div>
  );
}

// ── 3 同步事件 ───────────────────────────────────────────────────────────────

export function StoreSyncEvents({ api, storeNo }: { api: PayCenterApi; storeNo: string }) {
  const m = useCopy(STORE_EXTRAS_COPY);
  const q = useQuery({ queryKey: [KEY, "stores", "sync-events", api.source, storeNo], queryFn: () => api.stores.syncEvents(storeNo, { page: 1, size: 20 }) });
  if (q.isPending) return <Skeleton className="h-12 w-full" />;
  if (q.error) return <ErrorState error={q.error} onRetry={() => void q.refetch()} />;
  return (
    <MiniTable<StoreSyncEvent> rows={q.data.records} rowKey={(e) => e.eventNo} empty={m.syncEmpty} columns={[
      { header: m.colSource, cell: (e) => <span className="txt-caption">{e.sourceSystem} · {e.eventId.length > 24 ? `${e.eventId.slice(0, 24)}…` : e.eventId}</span> },
      { header: m.colChannel, cell: (e) => e.channel },
      { header: m.colRevision, cell: (e) => <span className="txt-caption">{e.revision}</span> },
      { header: m.colOutcome, cell: (e) => tr(m, `outcome_${e.outcome}`, e.outcome) },
      { header: m.colIssue, cell: (e) => (e.issue ? <span className="text-warning-ink">{e.issue}</span> : "—") },
      { header: m.colTime, cell: (e) => fmtTime(e.createdAt) },
    ]} />
  );
}
