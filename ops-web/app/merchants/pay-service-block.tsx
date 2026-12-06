"use client";

// 商家抽屉里的「支付服务」块：只读（台湾 P0 O1）。
//
// 支付商户只在主体资料首次写入时由 near-pay 建（S5b），主体资料只在支付中心「主体审核」一处审核，
// 这里不再提供「申请支付服务」：只显示支付商户、来源链接与资料审核状态，并链到支付中心。
// 只有持 merchant:merchant:pay-apply 的运营看得到（只给超管）。

import Link from "next/link";
import { payCenterHref } from "@/app/payment-center/module";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useCan } from "@/lib/use-can";
import { Button } from "@/components/ui/button";
import { Field } from "@/components/ui/drawer";
import type { MerchantsCopy } from "./copy";

export const PAY_APPLY_PERM = "merchant:merchant:pay-apply";

/** `active` 保留给调用方（页签切走时组件只是隐藏着）；只读块不占外层抽屉底栏，不再用它。 */
export function PayServiceBlock({ merchantNo, c }: { merchantNo: string; merchantName?: string; c: MerchantsCopy; active?: boolean }) {
  const allow = useCan();
  if (!allow(PAY_APPLY_PERM)) return null;
  return <PaymentDetails key={merchantNo} merchantNo={merchantNo} c={c} />;
}

function PaymentDetails({ merchantNo, c }: { merchantNo: string; c: MerchantsCopy }) {
  const status = useQuery({ queryKey: ["merchant-pay-service", merchantNo], queryFn: () => api.payServiceStatus(merchantNo), retry: false });

  return (
    <Field label={c.payServiceField}>
      <div className="mb-3 space-y-1 txt-caption" aria-live="polite">
        {status.isPending && <p>{c.payServiceLoading}</p>}
        {status.isError && <p role="alert">{c.payServiceLoadFailed}</p>}
        {status.data && !status.isError && <>
          <p>{c.payServiceSourceStatus}：{status.data.status}</p>
          {status.data.merchantRef && <p>{c.payServiceMerchantRef}：{status.data.merchantRef}</p>}
          {status.data.linkStatus && <p>{c.payServiceLinkStatus}：{status.data.linkStatus}</p>}
          {status.data.profileStatus && <p>{c.payServiceProfileStatus}：{status.data.profileStatus}</p>}
          {status.data.reviewReason && <p>{c.payServiceReviewReason}：{status.data.reviewReason}</p>}
          {/* 支付商户与进件都在支付中心（独立模块）里办，不再跳 near-pay 运营端 */}
          {status.data.merchantRef ? <>
            <p><Link className="focus-ring underline" href={payCenterHref("merchants", { action: "view", id: status.data.merchantRef })}>{c.payServiceMerchantOps}</Link></p>
            <p><Link className="focus-ring underline" href={payCenterHref("onboardings")}>{c.payServiceOnboardingOps}</Link></p>
          </> : <p className="text-muted-foreground">{c.payServiceNoOpsLink}</p>}
        </>}
      </div>
      <p className="mb-2 txt-caption text-muted-foreground">{c.payServiceReadOnly}</p>
      <Button size="sm" variant="outline" disabled={status.isFetching} onClick={() => void status.refetch()}>{c.payServiceRefresh}</Button>
    </Field>
  );
}
