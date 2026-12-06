"use client";

// 台湾 P0 主体审核（O1）与进件草稿（O3）共用的展示块：渠道资料、门店照片引用。
// 证件属敏感资料：没有 pay:merchant:view-sensitive 时只列项目、不取文件（near-pay 查看记审计）。
import * as React from "react";
import { useCopy } from "@/lib/use-copy";
import type { EntityMaterials } from "@/app/payment-center/_api/types";
import { ENTITY_REVIEW_COPY, type EntityReviewCopy } from "./entity-review-copy";
import { MiniTable } from "./shared";
import { entityChannelMaterials } from "@/app/payment-center/_api/tw-onboarding";
import { twChannelLabel } from "./tw-health";
import { TW_COPY } from "./tw-copy";

export const VIEW_SENSITIVE = "pay:merchant:view-sensitive";
export const useErc = () => useCopy(ENTITY_REVIEW_COPY);
export const erLabel = (e: EntityReviewCopy, prefix: string, v: string | null | undefined) => (v ? (e as Record<string, string>)[`${prefix}_${v}`] ?? v : "—");

/**
 * 草稿里引用的门店照片：只列用途与照片号。near-pay 运营端没有照片字节代理（A1 §7-4 未实现），所以不提供预览。
 */
export function StorePhotoList({ photos, empty }: { photos: [purpose: string, photoNo: string][]; empty: string }) {
  const e = useErc();
  if (!photos.length) return <p className="txt-body text-muted-foreground">{empty}</p>;
  return (
    <ul className="space-y-1 txt-body">
      {photos.map(([purpose, photoNo]) => <li key={purpose}>{erLabel(e, "ph", purpose)} · <span className="font-mono txt-caption">{photoNo}</span></li>)}
    </ul>
  );
}

/** 主体资料里的渠道资料：near-pay 原始 Draft 的 `channelMaterials.<渠道>.<键>`（A1 §7-3）。没有就整段不出。 */
export function EntityChannelMaterials({ fields }: { fields: EntityMaterials["fields"] }) {
  const e = useErc();
  const tw = useCopy(TW_COPY);
  const rows = Object.entries(entityChannelMaterials(fields)).flatMap(([ch, values]) => Object.entries(values).map(([k, v]) => ({ ch, k, v })));
  if (!rows.length) return null;
  return (
    <section>
      <h4 className="mb-2 txt-label text-muted-foreground">{e.sectionChannelMaterials}</h4>
      <MiniTable rows={rows} rowKey={(r) => `${r.ch}:${r.k}`} empty={e.emptyChannelMaterials} columns={[
        { header: e.cmChannel, cell: (r) => twChannelLabel(tw, r.ch) },
        { header: e.cmField, cell: (r) => <span className="font-mono txt-caption">{r.k}</span> },
        { header: e.cmValue, cell: (r) => <span className="break-all">{r.v ?? "—"}</span> },
      ]} />
    </section>
  );
}
