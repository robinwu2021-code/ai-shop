"use client";

// 主体审核（原「商户变更」ME04；台湾 P0 O1 起是主体资料唯一审核入口）。near-pay 没有跨商户的变更列表：
// 列表 = 资料待审核（profileStatus=SUBMITTED）的商户，审的是它最新的一版；列表补主体类型、证号末 4 码、申请门店、申请渠道、送审时间。
// 行操作：查看（资料字段 + 材料）· 主体资料（字段、证件、渠道资料、门店照片；证件与照片要 pay:merchant:view-sensitive）
// · 通过 / 驳回（理由弹框，pay:merchant:approve）· 退回补件（唯一退回口 entity-materials/request-more：勾主体字段、证件、渠道资料、照片）。
// 命令前现取这版资料的版本号。
import * as React from "react";
import { StatusBadge } from "@/components/ui/status-badge";
import { DetailActions, DetailBody } from "@/components/ui/detail-drawer";
import type { ActionSpec } from "@/components/ui/action-host";
import type { Column } from "@/components/ui/data-table";
import { PayListPage, PayRefCell } from "@/app/payment-center/_kit/pay-kit";
import { PROFILE_STATUSES, type MerchantRow } from "@/app/payment-center/_api/types";
import { fmtMarketTime } from "@/lib/utils";
import { DetailLoader, MiniTable, useRun, useStatusMap, useTabList, usePc } from "./shared";
import { EntityMoreForm, EntityPanel } from "./merchant-workspace";
import { erLabel, useErc } from "./entity-review";
import { twChannelLabel } from "./tw-health";
import { TW_COPY } from "./tw-copy";
import { useCopy } from "@/lib/use-copy";

const NAME = "merchant-changes";
const PURPOSES = ["GENERAL", "FIAT", "STORED_VALUE", "POINTS", "CRYPTO"] as const;

export function MerchantChangesTab({ header }: { header: React.ReactNode }) {
  const c = usePc();
  const er = useErc();
  const tw = useCopy(TW_COPY);
  const run = useRun(NAME);
  const purposeMap = useStatusMap("purpose", PURPOSES);
  const profileMap = useStatusMap("profile", PROFILE_STATUSES, { SUBMITTED: "info", APPROVED: "success", REJECTED: "danger", NEED_MORE: "warning" });
  const list = useTabList<MerchantRow, Record<string, never>>(NAME, {}, (api, q) => api.merchantChanges.list(q));
  const { api } = list;
  const rev = (r: MerchantRow | null) => r?.latestProfile?.revisionNo ?? "";
  const decide = (d: "approve" | "reject") => (r: MerchantRow | null, reason: string) => run(async () => {
    const detail = await api.merchantChanges.revision(r!.merchantNo, rev(r));
    return api.merchantChanges.decide(r!.merchantNo, rev(r), d, { expectedVersion: detail.version, reason });
  });
  const pending = (r: MerchantRow | null) => r?.latestProfile?.reviewStatus === "SUBMITTED";

  const actions: ActionSpec<MerchantRow>[] = [
    {
      key: "view", label: c.view, kind: "drawer", width: "w-[720px]", title: () => c.mcDetailTitle,
      render: (ctx) => (
        <DetailLoader name={NAME} id={`${ctx.row!.merchantNo}:${rev(ctx.row)}`} load={() => api.merchantChanges.revision(ctx.row!.merchantNo, rev(ctx.row))}>
          {(d) => {
            const p = d.record;
            const fields = Object.entries(p.profile ?? {});
            return (
              <DetailBody
                sections={[
                  { title: c.sectionBasic, fields: [
                    { label: c.merchantNo, value: <PayRefCell value={ctx.row!.merchantNo} /> },
                    { label: c.merchantName, value: ctx.row!.displayName },
                    { label: c.latestRevision, value: p.revision },
                    { label: c.colStatus, value: <StatusBadge value={p.reviewStatus} map={profileMap} /> },
                    { label: c.purpose, value: purposeMap[p.purpose]?.label ?? p.purpose },
                    { label: c.market, value: p.market },
                    { label: c.submittedBy, value: p.submittedBy },
                    { label: c.submittedAt, value: fmtMarketTime(p.submittedAt, p.market) },
                  ] },
                  { title: c.sectionProfileFields, content: <MiniTable rows={fields} rowKey={([k]) => k} empty={c.emptyProfileFields} columns={[
                    { header: c.fieldName, cell: ([k]) => <span className="font-mono txt-caption">{k}</span> },
                    { header: c.fieldValue, cell: ([, v]) => <span className="break-all">{v}</span> },
                  ]} /> },
                  { title: c.sectionMaterials, content: <MiniTable rows={p.materials ?? []} rowKey={(m) => m.ref} empty={c.emptyMaterials} columns={[
                    { header: c.materialKind, cell: (m) => m.kind },
                    { header: c.purpose, cell: (m) => m.purpose },
                    { header: c.materialRef, cell: (m) => <span className="font-mono txt-caption break-all">{m.ref}</span> },
                  ]} /> },
                ]}
                actions={<DetailActions ctx={ctx} keys={["entity", "reject", "requestMore", "approve"]} />}
              />
            );
          }}
        </DetailLoader>
      ),
    },
    { key: "approve", label: c.mcApprove, kind: "dialog", perm: "pay:merchant:approve", visible: pending,
      confirm: () => ({ title: c.mcApproveTitle, reasonHint: c.reasonHint }), run: decide("approve") },
    { key: "entity", label: er.entityAction, kind: "drawer", width: "w-[760px]", perm: "pay:merchant:approve", title: () => er.entityAction,
      render: (ctx) => <EntityPanel api={api} row={ctx.row!} /> },
    // 唯一退回口：勾选要补的主体字段 / 证件 / 渠道资料 / 门店照片（不允许只写理由）
    { key: "requestMore", label: er.entityMoreAction, kind: "drawer", width: "w-[560px]", perm: "pay:merchant:approve", visible: pending, title: () => c.mcMoreTitle,
      render: (ctx) => <EntityMoreForm api={api} row={ctx.row!} run={run} onDone={ctx.back ?? ctx.close} /> },
    { key: "reject", label: c.mcReject, kind: "dialog", perm: "pay:merchant:approve", danger: true, visible: pending,
      confirm: () => ({ title: c.mcRejectTitle, danger: true, reasonHint: c.reasonHint }), run: decide("reject") },
  ];

  const columns: Column<MerchantRow>[] = [
    { header: er.colEntity, cell: (r) => <span>{r.entityName ?? r.displayName}<br /><PayRefCell value={r.merchantNo} /></span> },
    { header: er.colLegalForm, cell: (r) => erLabel(er, "lf", r.legalForm) },
    { header: er.colRegLast4, cell: (r) => (r.registrationNoLast4 ? <span className="font-mono">{r.registrationNoLast4}</span> : "—") },
    { header: er.colApplyStore, cell: (r) => (r.applyStoreNo ? `${r.applyStoreName ?? ""} ${r.applyStoreNo}`.trim() : "—") },
    { header: er.colApplyChannels, cell: (r) => (r.applyChannels?.length ? r.applyChannels.map((x) => twChannelLabel(tw, x)).join("、") : "—") },
    { header: er.colSubmittedAt, cell: (r) => (r.submittedAt ? fmtMarketTime(r.submittedAt, r.market) : "—") },
    { header: c.latestRevision, numeric: true, cell: (r) => r.latestProfile?.revision ?? "—" },
    { header: c.colStatus, cell: (r) => (r.latestProfile ? <StatusBadge value={r.latestProfile.reviewStatus} map={profileMap} /> : "—") },
  ];

  return (
    <PayListPage<MerchantRow>
      header={header}
      help={er.erDesc}
      search={list.keyword}
      onSearch={list.setKeyword}
      searchPlaceholder={er.erSearch}
      query={list.query}
      page={list.page}
      size={list.size}
      onPage={list.setPage}
      onSize={list.setSize}
      columns={columns}
      rowKey={(r) => r.merchantNo}
      actions={actions}
      empty={c.emptyMerchantChanges}
    />
  );
}
