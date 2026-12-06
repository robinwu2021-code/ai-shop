"use client";

// 渠道进件核准后的交接说明（台湾 P0 O5）：核验 → 导入密钥 → 激活（自动绑首店）；自动绑定失败提示手工绑定。
// 进件已带 payMerchantNo 时读渠道账户详情，标出走到哪一步、缺哪几个密钥；没有账户时只列三步。
import * as React from "react";
import { useQuery } from "@tanstack/react-query";
import { Notice } from "@/components/ui/notice";
import { fill } from "@/lib/use-copy";
import { cn } from "@/lib/utils";
import type { PayCenterApi } from "@/app/payment-center/_api/api";
import type { ChannelAccountDetail, OnboardingRow } from "@/app/payment-center/_api/types";
import { handoverStage, missingSecrets, needsManualBind } from "@/app/payment-center/_api/account-activation";
import { useAac } from "./channel-accounts";

/** 三步清单；detail 给了就标出当前步骤（已完成划灰、当前加粗） */
export function HandoverSteps({ account, detail }: { account?: string | null; detail?: ChannelAccountDetail | null }) {
  const x = useAac();
  const state = detail?.account.activationState ?? null;
  const stage = handoverStage(state);
  const missing = detail ? missingSecrets(detail) : [];
  const steps = [
    fill(x.handover1, { account: account || x.handoverAccountPending }),
    x.handover2 + (stage === 1 && missing.length ? `（${missing.join("、")}）` : ""),
    x.handover3,
  ];
  return (
    <div className="space-y-2">
      <p className="txt-body">{x.handoverIntro}</p>
      {detail && state && <p className="txt-caption text-muted-foreground">{fill(x.handoverOpenAccount, { account: detail.account.payMerchantNo, state: (x as Record<string, string>)[`act_${state}`] ?? state })}</p>}
      <ol className="list-decimal space-y-1 pl-5 txt-body">
        {steps.map((s, i) => (
          <li key={i} className={cn(stage != null && i < stage && "text-muted-foreground line-through", stage === i && "font-medium")}>{s}</li>
        ))}
      </ol>
      {detail && needsManualBind(detail.account)
        ? <Notice tone="warning">{x.manualBind}</Notice>
        : <p className="txt-caption text-muted-foreground">{x.handoverFail}</p>}
    </div>
  );
}

/** 进件详情里的交接段：已核准才出 */
export function OnboardingHandover({ api, row }: { api: PayCenterApi; row: OnboardingRow }) {
  const no = row.payMerchantNo;
  const q = useQuery({ queryKey: ["pay-center", "onboardings", "handover-account", api.source, no], queryFn: () => api.channelAccounts.detail(no!), enabled: !!no, retry: false });
  return <HandoverSteps account={no} detail={q.data?.record ?? null} />;
}
