"use client";

// 结算与资金（矩阵 P-12.1）：只管页签、权限与挂载，每个页签的列表与弹窗在各自文件里。
import { Suspense, useEffect } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import { useCopy } from "@/lib/use-copy";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { useCan } from "@/lib/use-can";
import { movedToPayCenter } from "@/lib/pay-ops/moved-tabs";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { TabHeader } from "@/components/ui/tab-header";
import { FINANCE_COPY } from "./copy";
import { SettlementTab } from "./settlement-tab";
import { SplitTab } from "./split-tab";
import { RefundBackTab } from "./refund-back-tab";
import { InvoiceTab } from "./invoice-tab";
import { FeeRuleTab } from "./fee-rule-tab";
import { PayChannelTab } from "./pay-channel-tab";
import { SettleBatchTab } from "./settle-batch-tab";
import { DebtTab } from "./debt-tab";
import { ChannelMessageTab } from "./channel-message-tab";
import { PayoutAccountTab } from "./payout-account-tab";
import { SettleStatsTab } from "./settle-stats-tab";
import { PayablesTab } from "./payables-tab";
import { PurchaseInvoiceTab } from "./purchase-invoice-tab";
import { BuyerInvoiceTab } from "./buyer-invoice-tab";

const TAB_KEYS = ["settlements", "settle-batches", "splits", "refund-back", "payables",
  "purchase-invoices", "buyer-invoices", "rates", "pay-channels", "debts",
  "invoice", "channel-messages",
  "payout-accounts", "settle-stats"] as const;

export default function FinancePage() {
  return <Suspense fallback={null}><FinanceRoute /></Suspense>;
}

function FinanceRoute() {
  const router = useRouter();
  const tab = useSearchParams().get("tab");
  const target = tab === "points" ? "/points?tab=overview" : tab === "points-policy" ? "/points?tab=switches"
    : movedToPayCenter("/finance", tab);
  useEffect(() => { if (target) router.replace(target); }, [router, target]);
  return target ? null : <FinanceInner />;
}

function FinanceInner() {
  const c = useCopy(FINANCE_COPY);
  const tabs = useNavTabs("/finance", TAB_KEYS);
  const allow = useCan();
  const [tab, setTab] = usePageTab(tabs);

  const canExecute = allow("finance:settle:execute");
  const canEditRate = allow("finance:rate:update");
  /* 保证金抵扣动的是商家本金，与「看看谁欠着」不是一类权限 */
  const canPayout = allow("finance:payout:execute");
  /*
   * **读与写分开。** 这一屏上两处写口（个税规则 PUT、开票抬头 POST）后端判的都是
   * `finance:invoice:verify`，而此前界面用 `finance:invoice:read` 决定保存键亮不亮 ——
   * 于是只有读权限的人看到一枚**可点的保存键，点下去 403**。
   * 与后端同一套判据，是这个仓库反复强调的那条：两处不同就会出现「按钮亮着、点了报错」。
   */
  const canInvoiceWrite = allow("finance:invoice:verify");

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      {tab !== "rates" && tab !== "pay-channels" && tab !== "settle-batches"
        && tab !== "debts" && !canExecute && (
        <ReadOnlyNotice what={c.readOnlyWhat} perm="finance:settle:execute" note={c.readOnlyNote} className="mb-3" />
      )}

      {tab === "settlements" && <SettlementTab c={c} />}
      {tab === "splits" && <SplitTab c={c} />}
      {tab === "refund-back" && <RefundBackTab c={c} canExecute={canExecute} />}
      {tab === "invoice" && <InvoiceTab c={c} canWrite={canInvoiceWrite} />}
      {tab === "rates" && <FeeRuleTab c={c} canEdit={canEditRate} />}
      {tab === "pay-channels" && <PayChannelTab c={c} canEdit={canEditRate} />}
      {tab === "settle-batches" && <SettleBatchTab c={c} canExecute={canExecute} canPayout={canPayout} />}
      {tab === "debts" && <DebtTab c={c} canExecute={canPayout} />}
      {tab === "channel-messages" && <ChannelMessageTab c={c} />}
      {tab === "payout-accounts" && <PayoutAccountTab c={c} canAudit={canPayout} />}
      {tab === "settle-stats" && <SettleStatsTab c={c} />}
      {/*
        自营应付那一整条。**后端十个端点早已实现，此前运营端零入口** ——
        而这是今天唯一真能把钱付出去的路（第三方走分账，而分账网关是桩）。
        「登记付款」单独要 finance:payout:execute：制单与付款分权，
        虽然今天两个码都在 FINANCE 一个角色上（见 Perms 的注释），
        但界面按码判，将来拆角色时不用再改这里。
      */}
      {tab === "payables" && (
        <PayablesTab c={c} canEdit={allow("finance:settle:execute")}
          canPay={allow("finance:payout:execute")} />
      )}
      {tab === "purchase-invoices" && (
        <PurchaseInvoiceTab c={c} canVerify={allow("finance:invoice:verify")} />
      )}
      {tab === "buyer-invoices" && (
        <BuyerInvoiceTab c={c} canIssue={allow("finance:invoice:verify")} />
      )}
    </div>
  );
}
