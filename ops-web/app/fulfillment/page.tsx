"use client";

// 履约调度（矩阵 P-5.1）。
//
// ⚠️ 平台侧只做**调度与监控**，真正的核销动作在 B 端核销台（B-10.2）。
// 这两块必须成对交付：只做本页，货到了自提点仍然没人能核销（矩阵 §七「自提履约」链路）。
//
// 本文件只管页签、权限判断与挂载；列表、筛选、弹窗都在各自的 *-tab.tsx 里。
import { Suspense } from "react";
import { useCopy } from "@/lib/use-copy";
import { FULFILLMENT_COPY } from "./copy";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { useCan } from "@/lib/use-can";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { HelpNote } from "@/components/ui/help-note";
import { TabHeader } from "@/components/ui/tab-header";
import { BatchesTab } from "./batches-tab";
import { SortingTab } from "./sorting-tab";
import { RedeemTab } from "./redeem-tab";
import { ExpressTab } from "./express-tab";
import { FreightTab } from "./freight-tab";
import { CarrierTab } from "./carrier-tab";
import { OverdueTab } from "./overdue-tab";

const TAB_KEYS = ["batches", "sorting", "redeem", "express", "freight", "carrier", "overdue"] as const;

export default function FulfillmentPage() {
  return <Suspense fallback={null}><FulfillmentInner /></Suspense>;
}

function FulfillmentInner() {
  const c = useCopy(FULFILLMENT_COPY);
  const tabs = useNavTabs("/fulfillment", TAB_KEYS);
  const allow = useCan();
  const [tab, setTab] = usePageTab(tabs);

  // 推进/签收是写动作，后端判 rule:update（与 OpsDispatchController 一致），读码只够看
  const canEditRule = allow("fulfillment:rule:update");
  // 物流重放单独一个码：会真去调渠道、消耗快递100 的订阅额度（TDD-物流模块 O3）
  const canReplay = allow("fulfillment:logistics:replay");

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      <HelpNote className="mb-3">{c.notice}</HelpNote>

      {tab === "batches" && <BatchesTab c={c} canDispatch={canEditRule} />}
      {tab === "sorting" && <SortingTab c={c} />}
      {tab === "redeem" && <RedeemTab c={c} />}

      {tab === "express" && (
        <>
          {!canEditRule && <ReadOnlyNotice what={c.expressReadOnlyWhat} perm="fulfillment:rule:update" className="mb-3" />}
          <ExpressTab c={c} canEdit={canEditRule} canReplay={canReplay} />
        </>
      )}

      {tab === "freight" && (
        <>
          {!canEditRule && <ReadOnlyNotice what={c.freightReadOnlyWhat} perm="fulfillment:rule:update" className="mb-3" />}
          <FreightTab c={c} canEdit={canEditRule} />
        </>
      )}

      {tab === "carrier" && (
        <>
          {!canEditRule && <ReadOnlyNotice what={c.carrierReadOnlyWhat} perm="fulfillment:rule:update" className="mb-3" />}
          <CarrierTab c={c} canEdit={canEditRule} />
        </>
      )}

      {tab === "overdue" && <OverdueTab c={c} canEdit={canEditRule} />}
    </div>
  );
}
