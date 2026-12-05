"use client";

// 支付设置 › 规则 › 支付配置（OP01，单条记录也按「表格 + 行操作」呈现，编辑走抽屉）。审批流程 /approval-flows 在 v2 没有接口，已下架。
import * as React from "react";
import { DetailActions, DetailBody } from "@/components/ui/detail-drawer";
import { ActionForm } from "@/components/ui/action-form";
import { Notice } from "@/components/ui/notice";
import type { ActionSpec } from "@/components/ui/action-host";
import type { Column } from "@/components/ui/data-table";
import { PayListPage, useDraftOperator } from "@/app/payment-center/_kit/pay-kit";
import type { OperatingSettings } from "@/app/payment-center/_api/types";
import { fmtTime } from "@/lib/utils";
import { csv, joinCsv, reasonField, useRun, useTabList, usePc } from "./shared";

type SettingsRow = OperatingSettings & { id: "settings" };

export function SettingsTab({ header }: { header: React.ReactNode }) {
  const c = usePc();
  const operator = useDraftOperator();
  const run = useRun("settings");
  // 单条记录：表里只有一行，操作与其它页一致（查看 / 编辑）
  const list = useTabList<SettingsRow, Record<string, never>>("settings", {}, async (api) => {
    const s = await api.settings.get();
    return s ? { records: [{ ...s, id: "settings" as const }], total: 1 } : { records: [], total: 0 };
  });
  const { api } = list;
  const actions: ActionSpec<SettingsRow>[] = [
    {
      key: "view", label: c.view, kind: "drawer", title: () => c.settingsDetailTitle,
      render: (ctx) => {
        const s = ctx.row!;
        return <DetailBody sections={[{ title: c.sectionBasic, fields: [
          { label: c.market, value: s.market },
          { label: c.currency, value: `${s.currency} (${c.currencyScale} ${s.currencyScale})` },
          { label: c.timezone, value: s.timezone },
          { label: c.defaultChannel, value: s.defaultChannelCode },
          { label: c.channelOrder, value: joinCsv(s.channelOrder), full: true },
          { label: c.colUpdated, value: `${fmtTime(s.updatedAt)} · ${s.updatedBy ?? ""}`, full: true },
        ] }]} actions={<DetailActions ctx={ctx} keys={["edit"]} />} />;
      },
    },
    {
      key: "edit", label: c.edit, kind: "drawer", perm: "pay:channel:manage", title: () => c.editSettingsTitle,
      render: (ctx) => (
        <>
          <Notice tone="info" className="mb-4">{c.settingsNote}</Notice>
          <ActionForm notify={false}
            fields={[
              { key: "defaultChannelCode", label: c.defaultChannel, required: true, maxLength: 32 },
              { key: "channelOrder", label: c.channelOrder, required: true, help: c.channelOrderHelp },
              reasonField(c),
            ]}
            initial={{ defaultChannelCode: ctx.row!.defaultChannelCode ?? "", channelOrder: joinCsv(ctx.row!.channelOrder), reason: "" }}
            isEdit draft={operator ? { operator, page: "pay-settings", action: "edit", id: "settings" } : null} baseVersion={ctx.row!.version}
            onSubmit={(v) => run(() => api.settings.save({ expectedVersion: ctx.row!.version, defaultChannelCode: String(v.defaultChannelCode).trim(), channelOrder: csv(v.channelOrder), reason: String(v.reason) }))}
            onDone={ctx.back ?? ctx.close} />
        </>
      ),
    },
  ];
  const columns: Column<SettingsRow>[] = [
    { header: c.market, cell: (s) => s.market },
    { header: c.currency, cell: (s) => s.currency },
    { header: c.timezone, cell: (s) => s.timezone },
    { header: c.defaultChannel, cell: (s) => s.defaultChannelCode ?? "—" },
    { header: c.channelOrder, cell: (s) => joinCsv(s.channelOrder) },
    { header: c.colUpdated, cell: (s) => fmtTime(s.updatedAt) },
  ];
  return (
    <PayListPage<SettingsRow> header={header} help={c.settingsDesc}
      query={list.query} page={list.page} size={list.size} onPage={list.setPage} onSize={list.setSize}
      columns={columns} rowKey={(s) => s.id} actions={actions} empty={c.emptySettings} />
  );
}
