// 台湾 P0（M2）运营端的纯规则（可测）：渠道资料模板（K2 字段格式）的解析与前端预检、渠道目录表单 ↔ 命令体、
// 主体退回三类勾选、进件草稿里渠道资料 / 门店照片的键、预填草稿与卡单可做的操作。
// 服务端照样校验（near-pay MaterialSchema / OnboardingDraftService）；这里只让运营在提交前看到错在哪、不出无用按钮。
import { draftEditable, usesDraft } from "./onboarding-draft";
import {
  MATERIAL_FIELD_TYPES, type ChannelOnboardingProfile, type ChannelOnboardingSave, type EntityMaterials, type EntityRequestMore,
  type MaterialCondition, type MaterialField, type OnboardingDraft, type OnboardingRow,
} from "./types";

// ── 发票使用类型（台湾发票 P1 I-O1）──

export const INVOICE_USAGES = ["UNIFORM_INVOICE", "EXEMPT_SMALL", "NONE_NATURAL_PERSON"] as const;
export type InvoiceUsage = (typeof INVOICE_USAGES)[number];

/**
 * 主体资料里的发票使用类型（near-pay TW_ENTITY_3 的 invoiceUsage）。个人主体固定「未办税籍」（near-pay 保存时强制写入，
 * 旧修订没有这个键也一样）；公司、行号只认两种取值，没填或回送 NONE_NATURAL_PERSON 都算未申报（null），与 near-pay 一致。
 */
export function invoiceUsageOf(fields: Record<string, string | null> | null | undefined): { usage: InvoiceUsage | null; person: boolean } {
  const person = fields?.legalForm === "NATURAL_PERSON";
  if (person) return { usage: "NONE_NATURAL_PERSON", person };
  const v = fields?.invoiceUsage;
  return { usage: v === "UNIFORM_INVOICE" || v === "EXEMPT_SMALL" ? v : null, person };
}

// ── 渠道资料模板 ──

export const MAX_MATERIAL_FIELDS = 40;
const KEY_RE = /^[A-Za-z][A-Za-z0-9]{0,31}$/;
const KNOWN = new Set(["key", "label", "type", "required", "options", "multiple", "pattern", "maxLength", "min", "max", "visibleWhen", "requiredWhen", "keys", "sensitive"]);

/** ADDRESS 一个逻辑字段对应三个值键（K2） */
export function materialValueKeys(f: Pick<MaterialField, "key" | "type">): string[] {
  return f.type === "ADDRESS" ? [`${f.key}City`, `${f.key}Area`, `${f.key}Address`] : [f.key];
}

export type SchemaParse = { ok: true; fields: MaterialField[] } | { ok: false; error: string };

/**
 * 解析并预检模板（与 near-pay MaterialSchema.parse 同一套规则）：数组、≤40 项、key 字母开头 ≤32、类型在 K2 之内、
 * ENUM 要有选项、值键不重复（ADDRESS 展开）、条件只引用本表字段且只用 equals / notEquals / in 之一。空串 = 不接受主体进件（null）。
 */
export function parseMaterialSchema(input: string | MaterialField[] | null | undefined): SchemaParse {
  if (input == null || (typeof input === "string" && input.trim() === "")) return { ok: true, fields: [] };
  let raw: unknown = input;
  if (typeof input === "string") {
    try { raw = JSON.parse(input); } catch { return { ok: false, error: "not a JSON array of fields" }; }
  }
  if (!Array.isArray(raw)) return { ok: false, error: "not a JSON array of fields" };
  if (raw.length > MAX_MATERIAL_FIELDS) return { ok: false, error: `at most ${MAX_MATERIAL_FIELDS} fields` };
  const fields: MaterialField[] = [];
  const keys = new Set<string>();
  for (let i = 0; i < raw.length; i++) {
    const f = raw[i] as Record<string, unknown> | null;
    if (!f || typeof f !== "object" || Array.isArray(f)) return { ok: false, error: `field ${i} is empty` };
    const unknown = Object.keys(f).find((k) => !KNOWN.has(k));
    if (unknown) return { ok: false, error: `field ${i}: unknown property ${unknown}` };
    const key = String(f.key ?? "");
    if (!KEY_RE.test(key)) return { ok: false, error: `field ${i}: key must start with a letter, letters and digits only, ≤32` };
    if (typeof f.label !== "string" || !f.label.trim()) return { ok: false, error: `${key}: label required` };
    const type = String(f.type ?? "");
    if (!(MATERIAL_FIELD_TYPES as readonly string[]).includes(type)) return { ok: false, error: `${key}: unknown type ${type}` };
    const options = f.options as MaterialField["options"] | undefined;
    if (type === "ENUM" && (!Array.isArray(options) || options.length === 0 || options.some((o) => !o || !String(o.value ?? "").trim() || !String(o.label ?? "").trim())))
      return { ok: false, error: `${key}: ENUM needs options [{value,label}]` };
    if (f.pattern != null) {
      try { new RegExp(String(f.pattern)); } catch { return { ok: false, error: `${key}: invalid pattern` }; }
    }
    if (f.maxLength != null && (!Number.isInteger(f.maxLength) || (f.maxLength as number) < 1 || (f.maxLength as number) > 512)) return { ok: false, error: `${key}: maxLength 1–512` };
    const field: MaterialField = { ...(f as unknown as MaterialField), key, type, label: f.label };
    for (const k of materialValueKeys(field)) {
      if (keys.has(k)) return { ok: false, error: `duplicate key ${k}` };
      keys.add(k);
    }
    fields.push(field);
  }
  for (const f of fields) {
    for (const [name, c] of [["visibleWhen", f.visibleWhen], ["requiredWhen", f.requiredWhen]] as const) {
      if (!c) continue;
      const kinds = [c.equals != null, c.notEquals != null, c.in != null].filter(Boolean).length;
      if (kinds !== 1) return { ok: false, error: `${f.key}.${name}: exactly one of equals / notEquals / in` };
      if (!keys.has(c.field) || c.field === f.key) return { ok: false, error: `${f.key}.${name}: unknown field ${c.field}` };
    }
  }
  return { ok: true, fields };
}

/** 模板 → 文本框里的 JSON（两格缩进）；未配置为空串 */
export function schemaText(schema: ChannelOnboardingProfile["materialSchema"] | undefined): string {
  if (schema == null) return "";
  if (typeof schema === "string") {
    try { return JSON.stringify(JSON.parse(schema), null, 2); } catch { return schema; }
  }
  return JSON.stringify(schema, null, 2);
}

export function conditionHolds(c: MaterialCondition | undefined, values: Record<string, unknown>): boolean {
  if (!c) return true;
  const v = String(values[c.field] ?? "");
  if (c.equals != null) return v === c.equals;
  if (c.notEquals != null) return v !== c.notEquals;
  return (c.in ?? []).includes(v);
}

// ── 渠道目录表单 ↔ 命令 ──

export interface CatalogForm {
  apiOnboarding: string; legalForms: string; agentExtraDays: number | string; reviewDaysMin: number | string; reviewDaysMax: number | string;
  payMethods: string; materialSchema: string; storePhotos: string; logoUrl: string; reason: string;
}

const list = (csv: unknown) => String(csv ?? "").split(",").map((x) => x.trim()).filter(Boolean);
const intOrNull = (v: unknown) => (v === "" || v == null ? null : Number(v));

export function catalogForm(p: ChannelOnboardingProfile | null | undefined, apiOnboarding?: boolean): CatalogForm {
  return {
    apiOnboarding: String(p?.apiOnboarding ?? apiOnboarding ?? false), legalForms: (p?.legalForms ?? []).join(","),
    agentExtraDays: p?.agentExtraDays ?? 0, reviewDaysMin: p?.reviewDaysMin ?? "", reviewDaysMax: p?.reviewDaysMax ?? "",
    payMethods: (p?.payMethods ?? []).join(","), materialSchema: schemaText(p?.materialSchema), storePhotos: (p?.storePhotos ?? []).join(","),
    logoUrl: p?.logoUrl ?? "", reason: "",
  };
}

/** 表单 → PUT …/onboarding-profile 命令；校验不过返回错误文案键（由页面翻译）。行业 / 套餐本期隐藏，原值带回。 */
export function catalogSave(v: Record<string, unknown>, expectedVersion: number, keep: ChannelOnboardingProfile | null | undefined):
  { ok: true; body: ChannelOnboardingSave } | { ok: false; error: "schema" | "days" | "agentDays"; detail?: string } {
  const text = String(v.materialSchema ?? "").trim();
  const parsed = parseMaterialSchema(text);
  if (!parsed.ok) return { ok: false, error: "schema", detail: parsed.error };
  const min = intOrNull(v.reviewDaysMin), max = intOrNull(v.reviewDaysMax);
  if ((min != null && min < 0) || (max != null && max < 0) || (min != null && max != null && min > max)) return { ok: false, error: "days" };
  const api = String(v.apiOnboarding) === "true";
  const agent = api ? 0 : Number(v.agentExtraDays ?? 0);
  if (!Number.isInteger(agent) || agent < 0) return { ok: false, error: "agentDays" };
  return { ok: true, body: {
    expectedVersion, apiOnboarding: api, openModes: keep?.openModes ?? null, legalForms: list(v.legalForms),
    industryCodes: keep?.industryCodes ?? [], planCodes: keep?.planCodes ?? [], agentExtraDays: agent, reviewDaysMin: min, reviewDaysMax: max,
    payMethods: list(v.payMethods), materialSchema: text ? JSON.stringify(parsed.fields) : null, storePhotos: list(v.storePhotos),
    logoUrl: String(v.logoUrl ?? "").trim() || null, reason: String(v.reason ?? ""),
  } };
}

// ── 主体退回补件：三类一起 ──

/** 渠道资料勾选项的值：`渠道码:字段键` */
export const channelMaterialOption = (channel: string, key: string) => `${channel}:${key}`;

export function channelMaterialOptions(m: Pick<EntityMaterials, "channelMaterials">): { value: string; channel: string; key: string }[] {
  return Object.entries(m.channelMaterials ?? {}).flatMap(([channel, values]) => Object.keys(values ?? {}).map((key) => ({ value: channelMaterialOption(channel, key), channel, key })));
}

/** 勾选 → request-more 命令；四类都没勾返回 null（契约：退回必须选字段，不允许只写文字） */
export function buildEntityRequestMore(sel: { fields: string[]; documents: string[]; channelMaterials: string[]; photos: string[] }, expectedVersion: number, reason: string): EntityRequestMore | null {
  const channelMaterials: Record<string, string[]> = {};
  for (const v of sel.channelMaterials) {
    const i = v.indexOf(":");
    if (i <= 0) continue;
    (channelMaterials[v.slice(0, i)] ??= []).push(v.slice(i + 1));
  }
  const count = sel.fields.length + sel.documents.length + Object.keys(channelMaterials).length + sel.photos.length;
  return count ? { expectedVersion, reason, fields: sel.fields, documents: sel.documents, channelMaterials, photos: sel.photos } : null;
}

// ── 进件草稿：渠道资料与门店照片 ──

/** 草稿里渠道资料字段的键（预填时按冻结的模板版本写入） */
export const CHANNEL_MATERIAL_PREFIX = "CM_";
/** 草稿里门店照片引用的键（值为 photoNo） */
export const STORE_PHOTO_PREFIX = "PHOTO_";
export const channelMaterialCode = (key: string) => `${CHANNEL_MATERIAL_PREFIX}${key}`;
export const storePhotoCode = (purpose: string) => `${STORE_PHOTO_PREFIX}${purpose}`;

export function draftStorePhotos(d: Pick<OnboardingDraft, "fields">): [purpose: string, photoNo: string][] {
  return Object.entries(d.fields).filter(([k, v]) => k.startsWith(STORE_PHOTO_PREFIX) && !!v).map(([k, v]) => [k.slice(STORE_PHOTO_PREFIX.length), v]);
}

/** 表单值 → 草稿改动（只发变化的；空 = 清掉）。值键已按 ADDRESS 展开。 */
export function channelMaterialChanges(d: Pick<OnboardingDraft, "fields">, fields: MaterialField[], values: Record<string, unknown>): Record<string, string | null> {
  const out: Record<string, string | null> = {};
  for (const f of fields) {
    for (const k of materialValueKeys(f)) {
      const raw = values[k];
      const v = typeof raw === "boolean" ? String(raw) : String(raw ?? "").trim();
      const code = channelMaterialCode(k);
      if (v !== (d.fields[code] ?? "")) out[code] = v === "" ? null : v;
    }
  }
  return out;
}

// ── 预填草稿与卡单（O3 / O6）──

/**
 * 蓝新以外的渠道（LINE Pay、街口…）也有协作草稿（A1 §4，N3）：主体通过后系统预填 LEGAL_FORM / CONTACT_NAME / CM_* / PHOTO_*，
 * 由运营确认；运营仍可绕过草稿直接提交材料。
 */
export const otherChannelDraft = (r: Pick<OnboardingRow, "payChannel">) => !usesDraft(r);

const STUCK = ["WAITING_PLATFORM", "RETRY", "PREFILL_PENDING"];
/** 开单或预填还没成功（near-pay 定时任务按 retryAfter 补做） */
export const prefillStuck = (r: Pick<OnboardingRow, "channelRequest">) => !!r.channelRequest && STUCK.includes(r.channelRequest.state);
/** 手动「重试预填」：只有 PREFILL_PENDING 可以（A1 §8.5，其他状态 409） */
export const canRetryPrefill = (r: Pick<OnboardingRow, "channelRequest">) => r.channelRequest?.state === "PREFILL_PENDING";
/** 渠道退回了主体字段，等主体补件（R6）：此时不能确认草稿 */
export const blockedByEntity = (r: Pick<OnboardingRow, "channelRequest">) => r.channelRequest?.blockedBy === "ENTITY";

/** 预填好的草稿由运营确认（系统不代确认）：非蓝新、草稿可改、预填已完成、没被主体补件挡住 */
export function canConfirmPrefill(r: OnboardingRow): boolean {
  return otherChannelDraft(r) && draftEditable(r) && !prefillStuck(r) && !blockedByEntity(r);
}

/** 被驳回或已取消的进件可「重新进件」：开新单、复制原草稿（A1 §4） */
export const canRestart = (r: Pick<OnboardingRow, "status">) => r.status === "REJECTED" || r.status === "CANCELLED";

/** 代送渠道（非系统送件）登记结果：驳回必须写给商户看的说明 */
export function manualResultError(result: string, merchantReason: string): "needMerchantReason" | null {
  return result === "REJECTED" && !merchantReason.trim() ? "needMerchantReason" : null;
}
