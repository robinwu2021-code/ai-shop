"use client";

// 支付中心 P9 的嵌入式面板（TDD-支付中心运营页面 §2.15）：渠道账户改坐标；JSON 美化。资质与应用授权面板随 v2 下架（2026-12-05）。
// 每个面板只做一件事，挂在已有详情里；写操作走 run（统一提示与刷新）。
import * as React from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { ActionForm } from "@/components/ui/action-form";
import type { PayCenterApi } from "@/app/payment-center/_api/api";
import { ACCOUNT_MODES, FUNDS_PATHS, type ChannelAccountRow } from "@/app/payment-center/_api/types";
import { useCopy } from "@/lib/use-copy";
import { options, reasonField, usePc } from "./shared";
import { P9_COPY, type P9Copy } from "./p9-copy";

type Run = <R>(fn: () => Promise<R>, ok?: string) => Promise<R>;
const label = (m: P9Copy, prefix: string, v: string | null | undefined) => (v ? (m as unknown as Record<string, string>)[`${prefix}_${v}`] ?? v : "—");
const blank = (v: unknown) => { const s = String(v ?? "").trim(); return s ? s : null; };

/** 渠道账户改坐标（allowedActions 含 update，即 UNVERIFIED）。渠道商户号详情里是脱敏的，必须重填。 */
export function ChannelAccountEdit({ api, account, version, run, onDone }: { api: PayCenterApi; account: ChannelAccountRow; version: number; run: Run; onDone: () => void }) {
  const c = usePc();
  const m = useCopy(P9_COPY);
  const [open, setOpen] = React.useState(false);
  if (!open) return <Button size="sm" variant="outline" onClick={() => setOpen(true)}>{m.accountEdit}</Button>;
  return (
    <section className="space-y-3 rounded-card border border-border p-3" aria-label={m.accountEditTitle}>
      <h4 className="txt-label">{m.accountEditTitle}</h4>
      <Notice tone="info">{m.accountEditNote}</Notice>
      <ActionForm notify={false} draft={null /* 含渠道商户号等，不存本地草稿 */}
        fields={[
          { key: "channelMerchantId", label: m.channelMerchantId, required: true, maxLength: 64 },
          { key: "subMerchantId", label: m.subMerchantId, maxLength: 64 },
          { key: "accountMode", label: m.accountMode, type: "select", required: true, options: options(ACCOUNT_MODES, (v) => label(m, "mode", v)) },
          { key: "fundsPath", label: m.fundsPath, type: "select", required: true, options: options(FUNDS_PATHS, (v) => label(m, "path", v)) },
          { key: "parentPayMerchantNo", label: m.parentPayMerchantNo, maxLength: 64, help: m.parentHelp, disabledWhen: (v) => v.accountMode === "MERCHANT_OWN" },
          { key: "evidenceRef", label: m.evidenceRef, maxLength: 255, help: m.evidenceHelp, pattern: { re: "^(file:[\\w./:#@-]{1,250})?$", msg: "file:..." } },
          reasonField(c),
        ]}
        initial={{ channelMerchantId: "", subMerchantId: "", accountMode: account.accountMode ?? "MERCHANT_OWN", fundsPath: account.fundsPath ?? "DIRECT", parentPayMerchantNo: account.parentPayMerchantNo ?? "", evidenceRef: account.evidenceRef ?? "", reason: "" }}
        onSubmit={(v) => run(() => api.channelAccounts.update(account.payMerchantNo, {
          expectedVersion: version, channelMerchantId: String(v.channelMerchantId).trim(), subMerchantId: blank(v.subMerchantId),
          accountMode: String(v.accountMode), fundsPath: String(v.fundsPath),
          parentPayMerchantNo: v.accountMode === "MERCHANT_OWN" ? null : blank(v.parentPayMerchantNo), evidenceRef: blank(v.evidenceRef), reason: String(v.reason),
        }))}
        onDone={() => { setOpen(false); onDone(); }} />
    </section>
  );
}

export function prettyJson(s: string | null | undefined): string {
  if (!s) return "—";
  try { return JSON.stringify(JSON.parse(s), null, 2); } catch { return s; }
}
