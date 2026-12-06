"use client";

// 支付渠道的「进件配置」（台湾 P0 O2）：适用主体类型、送件方式（api_onboarding）、代送天数、审核天数区间、收款方式、
// 渠道资料模板（JSON 文本 + 前端预检 + 表单预览；服务端按 K2 格式再校验）、所需门店照片、logo。
// 走 PUT /channels/{code}/onboarding-profile，与渠道编辑共用行 version；保存后显示新的模板版本号。行业 / 套餐本期隐藏。
import * as React from "react";
import { Notice } from "@/components/ui/notice";
import { ActionForm } from "@/components/ui/action-form";
import type { FieldDef } from "@/components/ui/form-drawer";
import type { DetailSection } from "@/components/ui/detail-drawer";
import { fill } from "@/lib/use-copy";
import { notify } from "@/lib/notify";
import type { PayCenterApi } from "@/app/payment-center/_api/api";
import { ENTITY_LEGAL_FORMS, PAYMENT_METHODS, STORE_PHOTO_PURPOSES, type ChannelOnboardingProfile, type ChannelRow } from "@/app/payment-center/_api/types";
import { catalogForm, catalogSave, parseMaterialSchema } from "@/app/payment-center/_api/tw-onboarding";
import { erLabel, useErc } from "./entity-review";
import type { EntityReviewCopy } from "./entity-review-copy";
import { DetailLoader, MiniTable, reasonField, usePc } from "./shared";

const NAME = "channels";
type Run = <R>(fn: () => Promise<R>, ok?: string) => Promise<R>;
type DraftRef = { operator: string; page: string; action: string; id?: string } | null;

/** 模板预览：解析不过显示哪一项错，过了列出 Pocket 会看到的字段 */
export function MaterialSchemaPreview({ text }: { text: string }) {
  const e = useErc();
  const parsed = parseMaterialSchema(text);
  if (!parsed.ok) return <Notice tone="danger">{fill(e.schemaInvalid, { detail: parsed.error })}</Notice>;
  if (!parsed.fields.length) return <p className="txt-body text-muted-foreground">{text.trim() ? e.schemaPreviewEmpty : e.notConfigured}</p>;
  return (
    <MiniTable rows={parsed.fields} rowKey={(f) => f.key} empty={e.schemaPreviewEmpty} columns={[
      { header: e.cmField, cell: (f) => <span>{f.label} <span className="font-mono txt-caption text-muted-foreground">{f.key}</span></span> },
      { header: "type", cell: (f) => f.type },
      { header: e.required, cell: (f) => (f.required ? e.required : f.requiredWhen ? `${e.required}*` : e.optional) },
      { header: "options", cell: (f) => f.options?.map((o) => `${o.label}(${o.value})`).join("、") ?? "—" },
    ]} />
  );
}

function fields(e: EntityReviewCopy, c: ReturnType<typeof usePc>): FieldDef[] {
  return [
    { key: "apiOnboarding", label: e.submitMode, type: "select", required: true, options: [{ value: "true", label: e.submit_API }, { value: "false", label: e.submit_PLATFORM_AGENT }] },
    { key: "agentExtraDays", label: e.agentExtraDays, type: "number", min: 0, max: 365, help: e.agentExtraDaysHelp, disabledWhen: (v) => String(v.apiOnboarding) === "true" },
    { key: "reviewDaysMin", label: e.reviewDaysMin, type: "number", min: 0, max: 365 },
    { key: "reviewDaysMax", label: e.reviewDaysMax, type: "number", min: 0, max: 365 },
    { key: "legalForms", label: e.legalForms, type: "multiselect", csv: true, help: e.legalFormsHelp, options: ENTITY_LEGAL_FORMS.map((x) => ({ value: x, label: erLabel(e, "lf", x) })) },
    { key: "payMethods", label: e.payMethods, type: "multiselect", csv: true, options: PAYMENT_METHODS.map((x) => ({ value: x, label: x })) },
    { key: "storePhotos", label: e.storePhotos, type: "multiselect", csv: true, options: STORE_PHOTO_PURPOSES.map((x) => ({ value: x, label: erLabel(e, "ph", x) })) },
    { key: "logoUrl", label: e.logoUrl, maxLength: 512, pattern: { re: "^$|^https://.{1,500}$", msg: "https://" } },
    { key: "materialSchema", label: e.materialSchema, type: "textarea", rows: 12, help: e.materialSchemaHelp, maxLength: 32000 },
    reasonField(c),
  ];
}

export function ChannelOnboardingForm({ api, row, run, draft, onDone }: { api: PayCenterApi; row: ChannelRow; run: Run; draft: DraftRef; onDone: () => void }) {
  const e = useErc();
  const c = usePc();
  return (
    <DetailLoader name={NAME} id={`${row.channelCode}:onboarding`} load={() => api.channels.detail(row.channelCode)}>
      {(d) => {
        const ch = d.record;
        const keep = ch.onboarding ?? null;
        return (
          <>
            <Notice tone="info" className="mb-4">{e.onboardingProfileNote}</Notice>
            <ActionForm
              notify={false}
              fields={fields(e, c)}
              initial={catalogForm(keep, ch.apiOnboarding) as unknown as Record<string, unknown>}
              draft={draft}
              baseVersion={ch.version}
              onSubmit={async (v) => {
                const out = catalogSave(v, ch.version, keep);
                if (!out.ok) {
                  const msg = out.error === "schema" ? fill(e.schemaInvalid, { detail: out.detail ?? "" }) : out.error === "days" ? e.daysInvalid : e.agentDaysInvalid;
                  notify.error(msg);
                  throw new Error(msg);
                }
                await run(() => api.channels.saveOnboarding(ch.channelCode, out.body));
                const after = await api.channels.detail(ch.channelCode).catch(() => null);
                const v2 = after?.record.onboarding?.materialSchemaVersion;
                if (v2 != null) notify.info(fill(e.savedSchemaVersion, { v: v2 }));
              }}
              onDone={onDone}
              after={(v) => (
                <section className="mt-4">
                  <h4 className="mb-2 txt-label text-muted-foreground">{e.schemaPreview}{keep ? ` · ${e.schemaVersion} v${keep.materialSchemaVersion}` : ""}</h4>
                  <MaterialSchemaPreview text={String(v.materialSchema ?? "")} />
                </section>
              )}
            />
          </>
        );
      }}
    </DetailLoader>
  );
}

/** 渠道详情里的「进件配置」段 */
export function channelOnboardingSection(r: ChannelRow, e: EntityReviewCopy): DetailSection {
  const p: ChannelOnboardingProfile | null | undefined = r.onboarding;
  if (!p) return { title: e.sectionOnboarding, content: <p className="txt-body text-muted-foreground">{e.notConfigured}</p> };
  const days = p.reviewDaysMin != null || p.reviewDaysMax != null ? `${p.reviewDaysMin ?? "?"}–${p.reviewDaysMax ?? "?"}` : "—";
  const schema = typeof p.materialSchema === "string" ? p.materialSchema : JSON.stringify(p.materialSchema ?? null);
  return { title: e.sectionOnboarding, fields: [
    { label: e.submitMode, value: p.apiOnboarding ? e.submit_API : `${e.submit_PLATFORM_AGENT}（+${p.agentExtraDays}）` },
    { label: e.reviewDays, value: days },
    { label: e.legalForms, value: p.legalForms.length ? p.legalForms.map((x) => erLabel(e, "lf", x)).join("、") : "—" },
    { label: e.payMethods, value: p.payMethods.join("、") || "—" },
    { label: e.storePhotos, value: p.storePhotos.map((x) => erLabel(e, "ph", x)).join("、") || "—" },
    { label: e.schemaVersion, value: `v${p.materialSchemaVersion}` },
    { label: e.logoUrl, value: p.logoUrl ?? "—" },
    { label: e.schemaPreview, value: <MaterialSchemaPreview text={p.materialSchema == null ? "" : schema} />, full: true },
  ] };
}
