"use client";

// 台湾 P0 主体审核（O1）与进件草稿（O3）共用的展示块：本次申请（门店、渠道、同意书）、渠道资料、门店照片缩略图。
// 证件与门店照片属敏感资料：没有 pay:merchant:view-sensitive 时只列项目、不取文件（near-pay 查看记审计）。
import * as React from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { useCopy } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import { notify } from "@/lib/notify";
import type { EntityMaterials } from "@/app/payment-center/_api/types";
import { ENTITY_REVIEW_COPY, type EntityReviewCopy } from "./entity-review-copy";
import { MiniTable } from "./shared";
import { twChannelLabel } from "./tw-health";
import { TW_COPY } from "./tw-copy";
import { invoiceUsageOf } from "@/app/payment-center/_api/tw-onboarding";

export const VIEW_SENSITIVE = "pay:merchant:view-sensitive";
export const useErc = () => useCopy(ENTITY_REVIEW_COPY);
export const erLabel = (e: EntityReviewCopy, prefix: string, v: string | null | undefined) => (v ? (e as Record<string, string>)[`${prefix}_${v}`] ?? v : "—");

/** 门店照片缩略图：点「查看」才取字节（object URL，离开即回收）。 */
export function StorePhotoThumbs({ photos, load, empty }: { photos: [purpose: string, photoNo: string][]; load: (photoNo: string) => Promise<Blob>; empty: string }) {
  const e = useErc();
  const allow = useCan();
  const [shown, setShown] = React.useState<Record<string, string>>({});
  const urls = React.useRef<string[]>([]);
  React.useEffect(() => () => { urls.current.forEach((u) => URL.revokeObjectURL(u)); }, []);
  if (!photos.length) return <p className="txt-body text-muted-foreground">{empty}</p>;
  const canView = allow(VIEW_SENSITIVE);
  const view = async (photoNo: string) => {
    try {
      const url = URL.createObjectURL(await load(photoNo));
      urls.current.push(url);
      setShown((s) => ({ ...s, [photoNo]: url }));
    } catch (err) { notify.error(err instanceof Error ? err.message : String(err)); }
  };
  return (
    <div className="space-y-2">
      {!canView && <Notice tone="info">{e.sensitiveLocked}</Notice>}
      <div className="flex flex-wrap gap-3">
        {photos.map(([purpose, photoNo]) => (
          <figure key={purpose} className="w-40 space-y-1">
            {shown[photoNo]
              ? <img src={shown[photoNo]} alt={erLabel(e, "ph", purpose)} className="h-28 w-40 rounded-card object-cover" />
              : <div className="flex h-28 w-40 items-center justify-center rounded-card bg-muted">
                  {canView && <Button size="sm" variant="outline" onClick={() => void view(photoNo)}>{e.viewPhoto}</Button>}
                </div>}
            <figcaption className="txt-caption text-muted-foreground">{erLabel(e, "ph", purpose)} · <span className="font-mono">{photoNo}</span></figcaption>
          </figure>
        ))}
      </div>
    </div>
  );
}

/** 发票使用类型（台湾发票 P1 I-O1）：中文枚举 + 提示对照税籍登记证明；公司、行号未申报时另提示。 */
export function InvoiceUsageSection({ fields }: { fields: Record<string, string | null> }) {
  const e = useErc();
  const { usage, person } = invoiceUsageOf(fields);
  return (
    <section>
      <h4 className="mb-2 txt-label text-muted-foreground">{e.sectionInvoiceUsage}</h4>
      <p className="txt-body">{usage ? erLabel(e, "iu", usage) : e.iuUndeclared}</p>
      {!person && <Notice tone={usage ? "info" : "warning"} className="mt-2">{usage ? e.iuHint : e.iuUndeclaredHint}</Notice>}
    </section>
  );
}

/** 主体资料详情追加的三段：本次申请、渠道资料、门店照片。老数据（没有这些字段）整段不出。 */
export function EntityApplicationSections({ data, loadPhoto }: { data: EntityMaterials; loadPhoto: (photoNo: string) => Promise<Blob> }) {
  const e = useErc();
  const tw = useCopy(TW_COPY);
  const channels = data.channels ?? Object.keys(data.channelMaterials ?? {});
  const rows = Object.entries(data.channelMaterials ?? {}).flatMap(([ch, values]) => Object.entries(values ?? {}).map(([k, v]) => ({ ch, k, v })));
  if (!data.storeNo && !channels.length && !data.storePhotos && !data.consentVersion) return null;
  return (
    <>
      <section>
        <h4 className="mb-2 txt-label text-muted-foreground">{e.sectionApplication}</h4>
        <MiniTable<[string, string]> rowKey={(r) => r[0]} empty={e.emptyChannelMaterials} rows={[
          [e.applyStore, data.storeNo ? `${data.storeName ?? ""} ${data.storeNo}`.trim() : "—"],
          [e.applyChannels, channels.map((c) => twChannelLabel(tw, c)).join("、") || "—"],
          [e.consentVersion, data.consentVersion ?? "—"],
        ]} columns={[{ header: "", cell: (r) => r[0] }, { header: "", cell: (r) => r[1] }]} />
      </section>
      <section>
        <h4 className="mb-2 txt-label text-muted-foreground">{e.sectionChannelMaterials}</h4>
        <MiniTable rows={rows} rowKey={(r) => `${r.ch}:${r.k}`} empty={e.emptyChannelMaterials} columns={[
          { header: e.cmChannel, cell: (r) => twChannelLabel(tw, r.ch) },
          { header: e.cmField, cell: (r) => <span className="font-mono txt-caption">{r.k}</span> },
          { header: e.cmValue, cell: (r) => <span className="break-all">{r.v ?? "—"}</span> },
        ]} />
      </section>
      <section>
        <h4 className="mb-2 txt-label text-muted-foreground">{e.sectionStorePhotos}</h4>
        <StorePhotoThumbs photos={Object.entries(data.storePhotos ?? {})} load={loadPhoto} empty={e.emptyStorePhotos} />
      </section>
    </>
  );
}
