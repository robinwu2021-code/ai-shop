"use client";

// 售后治理（矩阵 P-6.1）：只管页签、权限与挂载。
// 矩阵 §七 六条必闭合链路里，「售后赔付」此前是唯一三端整条全缺的。
import { Suspense } from "react";
import { useCopy } from "@/lib/use-copy";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { useCan } from "@/lib/use-can";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { TabHeader } from "@/components/ui/tab-header";
import { AFTER_SALES_COPY } from "./copy";
import { TicketsTab } from "./tickets-tab";
import { RuleTab } from "./rule-tab";

const TAB_KEYS = ["tickets", "intervene", "fastrefund"] as const;

export default function AfterSalesPage() {
  return <Suspense fallback={null}><AfterSalesInner /></Suspense>;
}

function AfterSalesInner() {
  const c = useCopy(AFTER_SALES_COPY);
  const tabs = useNavTabs("/after-sales", TAB_KEYS);
  const allow = useCan();
  const [tab, setTab] = usePageTab(tabs);
  const canHandle = allow("aftersale:ticket:handle");

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      {tab !== "fastrefund" && !canHandle && (
        <ReadOnlyNotice what={c.readOnlyWhat} perm="aftersale:ticket:handle" note={c.readOnlyNote} className="mb-3" />
      )}

      {/* 同一张售后表的两个视图：key 不同，各自的筛选与分页互不带过去 */}
      {tab === "tickets" && <TicketsTab key="tickets" c={c} canHandle={canHandle} />}
      {tab === "intervene" && <TicketsTab key="intervene" c={c} canHandle={canHandle} intervene />}
      {tab === "fastrefund" && <RuleTab c={c} canApprove={allow("aftersale:refund:approve")} />}
    </div>
  );
}
