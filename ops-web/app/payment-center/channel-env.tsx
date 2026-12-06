"use client";

// 渠道的测试 / 正式环境（2026-12-07）：同一渠道两个环境并存——商户入驻后用测试账户试收款，或日后在正式环境做验证。
// 环境由渠道账户的测试标记决定；支付渠道、渠道账户、门店绑定三处共用这里的标记，文案在 channel-env-copy.ts。
import * as React from "react";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { useCopy } from "@/lib/use-copy";
import { CHANNEL_ENV_COPY } from "./channel-env-copy";

export const useEnvc = () => useCopy(CHANNEL_ENV_COPY);
export type Env = "SANDBOX" | "PRODUCTION";

/** 账户 / 绑定的环境：优先用 near-pay 给的 testMode，旧版只有渠道码时按 *_TEST 判 */
export function envOf(r: { testMode?: boolean; payChannel?: string }): Env {
  if (typeof r.testMode === "boolean") return r.testMode ? "SANDBOX" : "PRODUCTION";
  return r.payChannel?.endsWith("_TEST") ? "SANDBOX" : "PRODUCTION";
}

/** 正式渠道码（测试账户的旧码 LINEPAY_TEST → LINEPAY） */
export function formalChannel(r: { channelCode?: string; payChannel: string }): string {
  return r.channelCode || (r.payChannel.endsWith("_TEST") ? r.payChannel.slice(0, -5) : r.payChannel);
}

export function useEnvMap(): StatusMap<Env> {
  const c = useEnvc();
  return React.useMemo(() => ({ SANDBOX: { label: c.envSandbox, tone: "warning" as const }, PRODUCTION: { label: c.envProduction, tone: "success" as const } }), [c]);
}

export function EnvBadge({ env }: { env: Env }) {
  return <StatusBadge value={env} map={useEnvMap()} />;
}
