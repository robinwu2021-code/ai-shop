"use client";

// 营销活动（矩阵 P-7.1 券 / P-7.2 活动 / P-7.3 内容位 / P-7.4 会员权益）。
// 本页只管页签、权限判断与挂载；每个菜单项的列表与弹窗在各自的 *-tab.tsx 里。
import { Suspense } from "react";
import { useCopy } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { Notice } from "@/components/ui/notice";
import { TabHeader } from "@/components/ui/tab-header";
import { MARKETING_COPY } from "./copy";
import { CampaignsTab } from "./campaigns-tab";
import { CouponsTab } from "./coupons-tab";
import { ExposureTab } from "./exposure-tab";
import { IssuesTab } from "./issues-tab";
import { MemberTab } from "./member-tab";
import { PlatformAuditTab } from "./platform-audit-tab";
import { PlatformTab } from "./platform-tab";
import { SlotsTab } from "./slots-tab";

/*
 * promoCoupons / promoActivities 是**敞口**（P8 · O5–O6）：看的是「谁家的券会失控」，
 * 不是券本身。放在营销页而不是会员页 —— 权限码是 marketing:*，
 * 挂到会员下面会让看会员的人顺带拿到营销的入口。
 */
const TAB_KEYS = ["coupons", "issues", "campaigns", "slots", "member",
                  "promoCoupons", "promoActivities", "platform", "platformAudit"] as const;

export default function MarketingPage() {
  return <Suspense fallback={null}><MarketingInner /></Suspense>;
}

function MarketingInner() {
  const c = useCopy(MARKETING_COPY);
  const tabs = useNavTabs("/marketing", TAB_KEYS);
  const [tab, setTab] = usePageTab(tabs);
  const allow = useCan();

  // 券的两个码分开：建/改/改预算/启停/归档判 coupon:update，只有「发券」判 coupon:issue
  // （后端 OpsMarketingController 就是这么判的；此前全挂 issue，有 update 无 issue 的人点进去 403）
  const canEditCoupon = allow("marketing:coupon:update");
  const canEditCampaign = allow("marketing:campaign:update");
  const canEditMember = allow("marketing:member:update");

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      {tab === "coupons" && (
        <>
          {!canEditCoupon && <ReadOnlyNotice what={c.readOnlyWhat} perm="marketing:coupon:update" note={c.readOnlyNote} className="mb-3" />}
          <Notice className="mb-3">{c.couponNotice}</Notice>
          <CouponsTab c={c} canEdit={canEditCoupon} canIssue={allow("marketing:coupon:issue")} />
        </>
      )}
      {tab === "issues" && <IssuesTab c={c} />}
      {tab === "promoCoupons" && <ExposureTab c={c} kind="coupons" canStop={canEditCampaign} />}

      {tab === "campaigns" && (
        <>
          <Notice className="mb-3">{c.campaignNotice}</Notice>
          <CampaignsTab c={c} canEdit={canEditCampaign} />
        </>
      )}
      {tab === "promoActivities" && <ExposureTab c={c} kind="activities" canStop={canEditCampaign} />}
      {tab === "platform" && <PlatformTab c={c} canEdit={canEditCampaign} />}
      {tab === "platformAudit" && <PlatformAuditTab c={c} canReview={canEditCampaign} />}
      {tab === "slots" && <SlotsTab c={c} canEdit={allow("marketing:slot:update")} />}

      {tab === "member" && (
        <>
          {!canEditMember && <ReadOnlyNotice what={c.memberReadOnlyWhat} perm="marketing:member:update" className="mb-3" />}
          <MemberTab c={c} canEdit={canEditMember} />
        </>
      )}
    </div>
  );
}
