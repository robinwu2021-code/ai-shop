"use client";

// 订单管理（矩阵 P-4.1）：只管页签、权限与挂载，每个页签的列表与弹窗在各自文件里。
import { Suspense, useEffect } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import { movedToPayCenter } from "@/lib/pay-ops/moved-tabs";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { useCan } from "@/lib/use-can";
import { useCopy } from "@/lib/use-copy";
import { TabHeader } from "@/components/ui/tab-header";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { useLegacyPayTabRedirect } from "@/app/payment-center/module";
import { ORDERS_COPY } from "./copy";
import { SearchTab } from "./search-tab";
import { ReconTab } from "./recon-tab";
import { CloseRuleTab } from "./close-rule-tab";
import { ExceptionTab } from "./exception-tab";
import { ProxyTab } from "./proxy-tab";

const TAB_KEYS = ["search", "exception", "proxy", "pay", "repair", "close"] as const;

export default function OrdersPage() {
  return <Suspense fallback={null}><OrdersRoute /></Suspense>;
}

/** 支付对账两个页签的后端随内嵌支付删除，改看支付中心「对账差异」（near-pay /pay-ops/v2，TDD-主应用对接near-pay-v2 S6）。 */
function OrdersRoute() {
  const router = useRouter();
  const target = movedToPayCenter("/orders", useSearchParams().get("tab"));
  useEffect(() => { if (target) router.replace(target); }, [router, target]);
  return target ? null : <OrdersInner />;
}

function OrdersInner() {
  const c = useCopy(ORDERS_COPY);
  const tabs = useNavTabs("/orders", TAB_KEYS);
  const allow = useCan();
  const [tab, setTab] = usePageTab(tabs);
  useLegacyPayTabRedirect("/orders"); // 支付订单、支付异常已移到支付中心（V686）

  const canPay = allow("order:pay:repair");
  const canModify = allow("order:order:modify");
  const canProxy = allow("order:order:proxy");

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} desc={c.desc} />

      {tab === "exception" && (
        <>
          {!canModify && <ReadOnlyNotice what={c.exceptionReadOnlyWhat} perm="order:order:modify" className="mb-3" />}
          <ExceptionTab c={c} canModify={canModify} />
        </>
      )}

      {tab === "proxy" && (
        <>
          {!canProxy && <ReadOnlyNotice what={c.proxyReadOnlyWhat} perm="order:order:proxy" className="mb-3" />}
          <ProxyTab c={c} canProxy={canProxy} />
        </>
      )}

      {(tab === "pay" || tab === "repair" || tab === "close") && !canPay && (
        <ReadOnlyNotice what={c.payReadOnlyWhat} perm="order:pay:repair" note={c.payReadOnlyNote} className="mb-3" />
      )}

      {tab === "search" && <SearchTab c={c} />}
      {(tab === "pay" || tab === "repair") && !canPay && (
        <ReadOnlyNotice what={c.payReadOnlyWhat} perm="order:pay:repair" note={c.payReadOnlyNote} className="mb-3" />
      )}
      {/* 同一张差异表的两个视图：key 不同，各自的筛选与分页互不带过去 */}
      {tab === "pay" && <ReconTab key="pay" c={c} canPay={canPay} />}
      {tab === "repair" && <ReconTab key="repair" c={c} canPay={canPay} repair />}
      {tab === "close" && <CloseRuleTab c={c} canPay={canPay} />}
    </div>
  );
}
