"use client";

// 运营端 · 门店订单（TDD-运营端门店订单与异常收款页面）。一个路由三个页签：门店订单、终端收款（?tab=terminal）、异常收款（?tab=abnormal）。
// 三页都只读；接口在 ai-shop（/ops/store-orders、/ops/terminal-payments、/ops/abnormal-payments），权限 pay:order:view。
import { Suspense } from "react";
import { TabHeader } from "@/components/ui/tab-header";
import { useCan } from "@/lib/use-can";
import { useCopy } from "@/lib/use-copy";
import { useNavTabs, usePageTab } from "@/lib/use-page-tab";
import { STORE_ORDERS_COPY } from "./copy";
import { OrdersTab } from "./orders-tab";
import { TerminalTab } from "./terminal-tab";
import { AbnormalTab } from "./abnormal-tab";

const TAB_KEYS = ["orders", "terminal", "abnormal"] as const;

export default function StoreOrdersPage() {
  return <Suspense fallback={null}><StoreOrdersInner /></Suspense>;
}

function StoreOrdersInner() {
  const c = useCopy(STORE_ORDERS_COPY), can = useCan();
  const tabs = useNavTabs("/store-orders", TAB_KEYS);
  const [tab, setTab] = usePageTab(tabs);
  return <div className="space-y-4">
    <TabHeader tabs={tabs} value={tab} onChange={setTab} />
    {!can("pay:order:view") ? <p role="alert">{c.denied}</p>
      : tab === "terminal" ? <TerminalTab c={c} />
      : tab === "abnormal" ? <AbnormalTab c={c} />
      : <OrdersTab c={c} />}
  </div>;
}
