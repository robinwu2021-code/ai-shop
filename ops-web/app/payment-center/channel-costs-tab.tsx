"use client";

// 支付设置 › 规则 › 渠道成本（OP05，只增不改）。佣金规则、储值账户与交易 v2 后端已没有接口，已下架。
// 契约：near-pay docs/api/handbook/08-运营端P3a接口落地.md。
import { minorToMajor, percentOfBp } from "@ai-shop/core/money";
import * as React from "react";
import { StatusBadge } from "@/components/ui/status-badge";
import { FilterSelect } from "@/components/ui/filter-select";
import { DetailActions, DetailBody } from "@/components/ui/detail-drawer";
import { ActionForm } from "@/components/ui/action-form";
import { Notice } from "@/components/ui/notice";
import type { FieldDef } from "@/components/ui/form-drawer";
import type { ActionSpec } from "@/components/ui/action-host";
import type { Column } from "@/components/ui/data-table";
import { PayListPage, PayRefCell, useDraftOperator } from "@/app/payment-center/_kit/pay-kit";
import { RATE_STATUSES, type ChannelCostRow } from "@/app/payment-center/_api/types";
import { fmtTime } from "@/lib/utils";
import { DetailLoader, MiniTable, datetimePattern, parseLocalDateTime, reasonField, toMinor, useRun, useStatusMap, useTabList, usePc, usePayCenterApi, type C, amt, useInstanceCurrency } from "./shared";

const bps = percentOfBp;

function costFields(c: C): FieldDef[] {
  return [
    { key: "payChannel", label: c.channelCode, required: true, maxLength: 32, readOnlyOnEdit: true },
    { key: "payMethod", label: c.payMethodLabel, maxLength: 32, help: c.dimHelp, readOnlyOnEdit: true },
    { key: "legalForm", label: c.legalFormLabel, maxLength: 32, help: c.dimHelp, readOnlyOnEdit: true },
    { key: "market", label: c.market, maxLength: 8, help: c.dimHelp, readOnlyOnEdit: true },
    { key: "rateBps", label: c.rateBps, type: "number", required: true, min: 0, max: 10000, help: c.rateBpsHelp },
    { key: "minFee", label: c.minFee, type: "number", min: 0 },
    { key: "effectiveFrom", label: c.effectiveFrom, required: true, pattern: datetimePattern(c), help: c.effectiveFromHelp },
    reasonField(c),
  ];
}

export function ChannelCostsTab({ header }: { header: React.ReactNode }) {
  const c = usePc();
  const operator = useDraftOperator();
  const run = useRun("channel-costs");
  const api = usePayCenterApi();
  const statusMap = useStatusMap("rate", RATE_STATUSES, { ACTIVE: "success", SCHEDULED: "info", SUPERSEDED: "muted", DISABLED: "danger" });
  const cur = useInstanceCurrency();
  const list = useTabList<ChannelCostRow, { status: string }>("channel-costs", { status: "" }, (a, q) => a.channelCosts.list({ ...q, keyword: undefined, payChannel: q.keyword }));
  const save = (v: Record<string, unknown>) => ({
    reason: String(v.reason), payChannel: String(v.payChannel).trim(), payMethod: String(v.payMethod ?? "").trim() || undefined,
    legalForm: String(v.legalForm ?? "").trim() || undefined, market: String(v.market ?? "").trim() || undefined,
    rateBps: Number(v.rateBps), minFeeMinor: v.minFee === "" || v.minFee == null ? undefined : toMinor(v.minFee), effectiveFrom: parseLocalDateTime(v.effectiveFrom),
  });
  const actions: ActionSpec<ChannelCostRow>[] = [
    {
      key: "view", label: c.view, kind: "drawer", width: "w-[720px]", title: () => c.costDetailTitle,
      render: (ctx) => (
        <DetailLoader name="channel-costs" id={ctx.row!.costNo} load={async () => ({ d: await api.channelCosts.detail(ctx.row!.costNo), v: await api.channelCosts.versions(ctx.row!.costNo) })}>
          {({ d, v }) => {
            const r = d.record;
            return <DetailBody sections={[
              { title: c.sectionBasic, fields: [
                { label: c.revision, value: <PayRefCell value={r.costNo} /> },
                { label: c.colStatus, value: <StatusBadge value={r.status} map={statusMap} /> },
                { label: c.colChannel, value: r.payChannel },
                { label: c.payMethodLabel, value: r.payMethod },
                { label: c.legalFormLabel, value: r.legalForm },
                { label: c.market, value: r.market },
                { label: c.rateBps, value: `${r.rateBps} (${bps(r.rateBps)})` },
                { label: c.minFee, value: amt(r.minFeeMinor, cur) },
                { label: c.effectiveFrom, value: fmtTime(r.effectiveFrom) },
                { label: c.colCreated, value: `${fmtTime(r.createdAt)} · ${r.createdBy ?? ""}` },
                { label: c.reasonField, value: r.remark, full: true },
              ] },
              { title: c.sectionRevisions, content: <MiniTable rows={v.filter((x) => x.costNo !== r.costNo)} rowKey={(x) => x.costNo} empty={c.emptyCostVersions} columns={[
                { header: c.revision, cell: (x) => x.costNo },
                { header: c.rateBps, numeric: true, cell: (x) => bps(x.rateBps) },
                { header: c.effectiveFrom, cell: (x) => fmtTime(x.effectiveFrom) },
                { header: c.colStatus, cell: (x) => <StatusBadge value={x.status} map={statusMap} /> },
              ]} /> },
            ]} actions={<DetailActions ctx={ctx} keys={d.allowedActions.includes("revise") ? ["revise"] : []} />} />;
          }}
        </DetailLoader>
      ),
    },
    {
      key: "revise", label: c.reviseCost, kind: "drawer", perm: "pay:channel-cost:manage", width: "w-[560px]", title: () => c.reviseCostTitle, visible: (r) => r?.status !== "DISABLED",
      render: (ctx) => (
        <>
          <Notice tone="info" className="mb-4">{c.reviseNote}</Notice>
          <ActionForm notify={false} fields={costFields(c)} isEdit
            initial={{ payChannel: ctx.row!.payChannel, payMethod: ctx.row!.payMethod, legalForm: ctx.row!.legalForm, market: ctx.row!.market, rateBps: ctx.row!.rateBps, minFee: minorToMajor(ctx.row!.minFeeMinor), effectiveFrom: "", reason: "" }}
            draft={operator ? { operator, page: "pay-channel-costs", action: "revise", id: ctx.row!.costNo } : null}
            onSubmit={(v) => run(async () => api.channelCosts.revise(ctx.row!.costNo, { ...save(v), expectedVersion: (await api.channelCosts.detail(ctx.row!.costNo)).version }))}
            onDone={ctx.back ?? ctx.close} />
        </>
      ),
    },
  ];
  const pageActions: ActionSpec<ChannelCostRow>[] = [{
    key: "create", label: c.create, kind: "drawer", perm: "pay:channel-cost:manage", width: "w-[560px]", title: () => c.createCostTitle,
    render: (ctx) => (
      <ActionForm notify={false} fields={costFields(c)}
        initial={{ payChannel: "", payMethod: "", legalForm: "", market: "TW", rateBps: "", minFee: 0, effectiveFrom: "", reason: "" }}
        draft={operator ? { operator, page: "pay-channel-costs", action: "create" } : null}
        onSubmit={(v) => run(() => api.channelCosts.create(save(v)))} onDone={ctx.close} />
    ),
  }];
  const columns: Column<ChannelCostRow>[] = [
    { header: c.colChannel, cell: (r) => r.payChannel },
    { header: c.payMethodLabel, cell: (r) => r.payMethod },
    { header: c.market, cell: (r) => r.market },
    { header: c.rateBps, numeric: true, cell: (r) => bps(r.rateBps) },
    { header: c.minFee, numeric: true, cell: (r) => amt(r.minFeeMinor, cur) },
    { header: c.effectiveFrom, cell: (r) => fmtTime(r.effectiveFrom) },
    { header: c.colStatus, cell: (r) => <StatusBadge value={r.status} map={statusMap} /> },
  ];
  return (
    <PayListPage<ChannelCostRow> header={header} help={c.costsDesc} search={list.keyword} onSearch={list.setKeyword} searchPlaceholder={c.channelsSearch}
      filters={<FilterSelect value={list.filters.status} onChange={(v) => list.setFilter("status", v)} options={statusMap} allLabel={c.allStatus} />}
      query={list.query} page={list.page} size={list.size} onPage={list.setPage} onSize={list.setSize}
      columns={columns} rowKey={(r) => r.costNo} actions={actions} pageActions={pageActions}
      resolve={(id) => api.channelCosts.detail(id).then((d) => d.record)} draftPage="pay-channel-costs" empty={c.emptyCosts} />
  );
}
