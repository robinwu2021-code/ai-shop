"use client";

// 团购与求团（矩阵 P-8）。C 端已实现，B/P 两端此前全缺 ——
// 用户能发起求团，但没人能指派商家报价，功能是断的。
//
// 报价治理遵循 ADR-003：**不做事前审核**，靠锁价 + 改价公示 + 信用约束。
// 所以这页没有「报价审核」，只有「指派、改价留痕、毁约记录」。
//
// 本页只管页签、权限判断与挂载；列表与弹窗在各自的 *-tab.tsx 里。
import { Suspense } from "react";
import { MAX_MERCHANT_BREACH, MAX_QUOTE_PRICE_CHANGES } from "@/lib/constants";
import { fill, useCopy } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { Notice } from "@/components/ui/notice";
import { TabHeader } from "@/components/ui/tab-header";
import { GROUPS_COPY } from "./copy";
import { CampaignsTab } from "./campaigns-tab";
import { DemandsTab } from "./demands-tab";
import { QuotesTab } from "./quotes-tab";

const TAB_KEYS = ["campaigns", "demands", "quotes"] as const;

export default function GroupsPage() {
  return <Suspense fallback={null}><GroupsInner /></Suspense>;
}

function GroupsInner() {
  const c = useCopy(GROUPS_COPY);
  const tabs = useNavTabs("/groups", TAB_KEYS);
  const [tab, setTab] = usePageTab(tabs);
  const allow = useCan();
  const canAudit = allow("group:campaign:audit");
  const canAssign = allow("group:demand:assign");

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      {tab === "campaigns" && !canAudit && (
        <ReadOnlyNotice what={c.readOnlyAuditWhat} perm="group:campaign:audit" note={c.readOnlyAuditNote} className="mb-3" />
      )}
      {tab !== "campaigns" && !canAssign && (
        <ReadOnlyNotice what={c.readOnlyMatchWhat} perm="group:demand:assign" note={c.readOnlyMatchNote} className="mb-3" />
      )}

      {tab === "campaigns" && <CampaignsTab c={c} canAudit={canAudit} />}
      {tab === "demands" && (
        <>
          <Notice className="mb-3">{c.demandNotice}</Notice>
          <DemandsTab c={c} canAssign={canAssign} />
        </>
      )}
      {tab === "quotes" && (
        <>
          <Notice className="mb-3">{fill(c.quoteNotice, { max: MAX_QUOTE_PRICE_CHANGES, breach: MAX_MERCHANT_BREACH })}</Notice>
          <QuotesTab c={c} canManage={canAssign} />
        </>
      )}
    </div>
  );
}
