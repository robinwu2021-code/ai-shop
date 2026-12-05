"use client";

// 退款复核规则（near-pay /refund-review-rules）：按门店 / 市场设复核门槛；改规则生成新修订（expectedRevision，冲突 409）；停用。
import * as React from "react";
import { useCopy } from "@/lib/use-copy";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { FilterSelect } from "@/components/ui/filter-select";
import { DetailActions, DetailBody } from "@/components/ui/detail-drawer";
import { ActionForm } from "@/components/ui/action-form";
import { Notice } from "@/components/ui/notice";
import type { FieldDef } from "@/components/ui/form-drawer";
import type { ActionSpec } from "@/components/ui/action-host";
import type { Column } from "@/components/ui/data-table";
import { PayListPage, PayRefCell, useDraftOperator } from "@/app/payment-center/_kit/pay-kit";
import { REFUND_RULE_SCOPE_TYPES, type RefundReviewRuleRow } from "@/app/payment-center/_api/types";
import { fmtTime, money } from "@/lib/utils";
import { fromMinor, options, reasonField, toMinor, useRun, useTabList, usePc } from "./shared";
import { P13_COPY, type P13Copy } from "./p13-copy";

const NAME = "refund-rules";
const label = (m: P13Copy, prefix: string, v: string) => (m as unknown as Record<string, string>)[`${prefix}_${v}`] ?? v;
const numOrNull = (v: unknown) => (v === "" || v == null || Number.isNaN(Number(v)) ? null : Number(v));
const minorOrNull = (v: unknown) => { const n = numOrNull(v); return n == null ? null : toMinor(n); };
/** 百万分比 ↔ 百分比（1% = 10000 ppm） */
const toPpm = (v: unknown) => { const n = numOrNull(v); return n == null ? null : Math.round(n * 10000); };
const fromPpm = (v: number | null) => (v == null ? "" : v / 10000);

function thresholdFields(m: P13Copy): FieldDef[] {
  return [
    { key: "singleLimit", label: m.ruSingle, type: "number", min: 0, help: m.ruThresholdHelp },
    { key: "dailyLimit", label: m.ruDaily, type: "number", min: 0 },
    { key: "ratioPct", label: m.ruRatio, type: "number", min: 0, max: 100 },
    { key: "maxDays", label: m.ruMaxDays, type: "number", min: 0 },
    { key: "forceReview", label: m.ruForce, type: "switch" },
  ];
}

export function RefundRulesTab({ header }: { header: React.ReactNode }) {
  const c = usePc();
  const m = useCopy(P13_COPY);
  const operator = useDraftOperator();
  const run = useRun(NAME);
  const scopeMap = React.useMemo<StatusMap<string>>(() => Object.fromEntries(REFUND_RULE_SCOPE_TYPES.map((v) => [v, { label: label(m, "st_scope", v), tone: "muted" as const }])), [m]);
  const ruleMap = React.useMemo<StatusMap<string>>(() => ({ ACTIVE: { label: label(m, "st_rule", "ACTIVE"), tone: "success" }, RETIRED: { label: label(m, "st_rule", "RETIRED"), tone: "muted" } }), [m]);
  const historyMap = React.useMemo<StatusMap<string>>(() => ({ true: { label: m.ruHistory, tone: "muted" } }), [m]);
  const list = useTabList<RefundReviewRuleRow, { history: string }>(NAME, { history: "" }, async (api, q) => {
    const all = await api.refundRules.list({ history: q.history === "true" });
    const kw = String(q.keyword ?? "").trim().toLowerCase();
    const hit = kw ? all.filter((r) => r.ruleNo.toLowerCase().includes(kw) || r.scopeNo.toLowerCase().includes(kw)) : all;
    const page = Number(q.page), size = Number(q.size);
    return { records: hit.slice((page - 1) * size, page * size), total: hit.length };
  });
  const { api } = list;
  const draft = (action: string, id?: string) => (operator ? { operator, page: "pay-refund-rules", action, id } : null);
  const active = (r: RefundReviewRuleRow | null) => !!r && r.status === "ACTIVE";
  const money0 = (v: number | null) => (v == null ? m.ruNone : money(v, "TWD"));
  const pct = (v: number | null) => (v == null ? m.ruNone : `${v / 10000}%`);
  const days = (v: number | null) => (v == null ? m.ruNone : String(v));
  const rowKey = (r: RefundReviewRuleRow) => `${r.ruleNo}#${r.revision}`;
  const thresholds = (v: Record<string, unknown>) => ({
    singleLimitMinor: minorOrNull(v.singleLimit), dailyLimitMinor: minorOrNull(v.dailyLimit), ratioPpm: toPpm(v.ratioPct), maxDays: numOrNull(v.maxDays), forceReview: v.forceReview === true,
  });
  const initialOf = (r: RefundReviewRuleRow | null) => ({
    singleLimit: r?.singleLimitMinor == null ? "" : fromMinor(r.singleLimitMinor), dailyLimit: r?.dailyLimitMinor == null ? "" : fromMinor(r.dailyLimitMinor),
    ratioPct: fromPpm(r?.ratioPpm ?? null), maxDays: r?.maxDays ?? "", forceReview: r?.forceReview ?? false, reason: "",
  });

  const actions: ActionSpec<RefundReviewRuleRow>[] = [
    {
      key: "view", label: c.view, kind: "drawer", width: "w-[600px]", title: () => m.ruDetailTitle,
      render: (ctx) => {
        const r = ctx.row!;
        return (
          <DetailBody
            sections={[{ title: c.sectionBasic, fields: [
              { label: m.ruRevision, value: <PayRefCell value={r.ruleNo} /> },
              { label: c.colStatus, value: <StatusBadge value={r.status} map={ruleMap} /> },
              { label: m.ruScopeType, value: <StatusBadge value={r.scopeType} map={scopeMap} /> },
              { label: m.ruScopeNo, value: r.scopeNo },
              { label: m.ruRevision, value: String(r.revision) },
              { label: m.ruSingle, value: money0(r.singleLimitMinor) },
              { label: m.ruDaily, value: money0(r.dailyLimitMinor) },
              { label: m.ruRatio, value: pct(r.ratioPpm) },
              { label: m.ruMaxDays, value: days(r.maxDays) },
              { label: m.ruForce, value: r.forceReview ? c.yes : c.no },
              { label: c.colCreated, value: fmtTime(r.createdAt) },
            ] }]}
            actions={<DetailActions ctx={ctx} keys={["retire", "edit"]} />}
          />
        );
      },
    },
    {
      key: "edit", label: m.ruEdit, kind: "drawer", perm: "pay:refund-rule:manage", width: "w-[520px]", title: () => m.ruEditTitle, visible: active,
      render: (ctx) => (
        <>
          <Notice tone="info" className="mb-4">{m.ruEditNote}</Notice>
          <ActionForm notify={false} isEdit fields={[...thresholdFields(m), reasonField(c)]} initial={initialOf(ctx.row)} draft={draft("edit", ctx.row!.ruleNo)}
            onSubmit={(v) => run(() => api.refundRules.revise(ctx.row!.ruleNo, { expectedRevision: ctx.row!.revision, ...thresholds(v), reason: String(v.reason) }))}
            onDone={ctx.back ?? ctx.close} />
        </>
      ),
    },
    {
      key: "retire", label: m.ruRetire, kind: "dialog", perm: "pay:refund-rule:manage", danger: true, visible: active,
      confirm: () => ({ title: m.ruRetireTitle, desc: m.ruRetireDesc, danger: true, reasonHint: c.reasonHint }),
      run: (r, reason) => run(() => api.refundRules.retire(r!.ruleNo, reason)),
    },
  ];

  const pageActions: ActionSpec<RefundReviewRuleRow>[] = [{
    key: "create", label: m.ruCreate, kind: "drawer", perm: "pay:refund-rule:manage", width: "w-[520px]", title: () => m.ruCreateTitle,
    render: (ctx) => (
      <ActionForm notify={false} draft={draft("create")}
        fields={[
          { key: "scopeType", label: m.ruScopeType, type: "select", required: true, options: options(REFUND_RULE_SCOPE_TYPES, (v) => label(m, "st_scope", v)) },
          { key: "scopeNo", label: m.ruScopeNo, required: true, maxLength: 64, help: m.ruScopeHelp },
          ...thresholdFields(m), reasonField(c),
        ]}
        initial={{ scopeType: "STORE", scopeNo: "", ...initialOf(null) }}
        onSubmit={(v) => run(() => api.refundRules.create({ scopeType: String(v.scopeType), scopeNo: String(v.scopeNo).trim(), ...thresholds(v), reason: String(v.reason) }))}
        onDone={ctx.close} />
    ),
  }];

  const columns: Column<RefundReviewRuleRow>[] = [
    { header: m.ruScopeType, cell: (r) => <StatusBadge value={r.scopeType} map={scopeMap} /> },
    { header: m.ruScopeNo, cell: (r) => <PayRefCell value={r.scopeNo} /> },
    { header: m.ruSingle, numeric: true, cell: (r) => money0(r.singleLimitMinor) },
    { header: m.ruDaily, numeric: true, cell: (r) => money0(r.dailyLimitMinor) },
    { header: m.ruRatio, numeric: true, cell: (r) => pct(r.ratioPpm) },
    { header: m.ruForce, cell: (r) => (r.forceReview ? c.yes : c.no) },
    { header: m.ruRevision, numeric: true, cell: (r) => r.revision },
    { header: c.colStatus, cell: (r) => <StatusBadge value={r.status} map={ruleMap} /> },
  ];

  return (
    <PayListPage<RefundReviewRuleRow>
      header={header}
      help={m.ruDesc}
      search={list.keyword}
      onSearch={list.setKeyword}
      filters={<FilterSelect value={list.filters.history} onChange={(v) => list.setFilter("history", v)} options={historyMap} allLabel={m.ruActiveOnly} />}
      query={list.query}
      page={list.page}
      size={list.size}
      onPage={list.setPage}
      onSize={list.setSize}
      columns={columns}
      rowKey={rowKey}
      actions={actions}
      pageActions={pageActions}
      draftPage="pay-refund-rules"
      empty={m.ruEmpty}
    />
  );
}
