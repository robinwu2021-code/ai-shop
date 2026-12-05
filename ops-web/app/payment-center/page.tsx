"use client";

// 支付中心（TDD-支付中心运营页面 P1）：near-pay 运营页面的原生化。
// 一个路由、按 ?tab= 切页签；页签名字与权限码登记在 lib/pay-ops/center-tabs.ts（菜单由统一网关落库前的过渡）。
// 每个页签是一张「表格 + 行操作」，操作只走抽屉（单层）与弹框，编辑存本地草稿 —— 骨架见 components/ui/list-page.tsx。
import * as React from "react";
import { Suspense } from "react";
import { TabHeader } from "@/components/ui/tab-header";
import { EmptyState } from "@/components/ui/misc";
import { useCan } from "@/lib/use-can";
import { useI18n } from "@/lib/i18n";
import { toTraditional } from "@/lib/i18n/zh-tw";
import { useCopy } from "@/lib/use-copy";
import { usePageTab } from "@/lib/use-page-tab";
import { useRouter, useSearchParams } from "next/navigation";
import { PAY_CENTER_GROUP_LABEL, PAY_CENTER_TABS, REMOVED_TAB_REDIRECT, payCenterHref, type PayCenterTabKey } from "@/app/payment-center/module";
import { PAY_CENTER_COPY } from "./copy";
import { OrdersTab } from "./orders-tab";
import { ExceptionsTab } from "./exceptions-tab";
import { MerchantsTab } from "./merchants-tab";
import { StoresTab } from "./stores-tab";
import { OnboardingsTab } from "./onboardings-tab";
import { ApprovalsTab } from "./approvals-tab";
import { ChannelsTab } from "./channels-tab";
import { ProductsTab } from "./products-tab";
import { AdaptersTab } from "./adapters-tab";
import { ChannelAccountsTab } from "./channel-accounts-tab";
import { AccountTransfersTab } from "./account-transfers-tab";
import { TestMerchantsTab } from "./test-merchants-tab";
import { ChannelBillsTab } from "./channel-bills-tab";
import { DataScopesTab } from "./data-scopes-tab";
import { MerchantChangesTab } from "./merchant-changes-tab";
import { TerminalsTab } from "./terminals-tab";
import { RefundReviewsTab } from "./refund-reviews-tab";
import { RefundRulesTab } from "./refund-rules-tab";
import { OutboxTab } from "./outbox-tab";
import { MembersTab } from "./members-tab";
import { RepairsTab } from "./repairs-tab";
import { AuditTab } from "./audit-tab";
import { SettingsTab } from "./settings-tab";
import { ReconDiffsTab } from "./recon-diffs-tab";
import { ChannelCostsTab } from "./channel-costs-tab";

export default function PaymentCenterPage() {
  return <Suspense fallback={null}><PaymentCenterInner /></Suspense>;
}

const TAB_COMPONENT: Record<PayCenterTabKey, React.ComponentType<{ header: React.ReactNode }>> = {
  // 支付设置
  channels: ChannelsTab,
  products: ProductsTab,
  adapters: AdaptersTab,
  "channel-accounts": ChannelAccountsTab,
  "channel-account-transfers": AccountTransfersTab,
  "refund-rules": RefundRulesTab,
  "channel-costs": ChannelCostsTab,
  settings: SettingsTab,
  "data-scopes": DataScopesTab,
  "audit-events": AuditTab,
  "outbox-events": OutboxTab,
  "test-merchants": TestMerchantsTab,
  // 收单业务
  approvals: ApprovalsTab,
  merchants: MerchantsTab,
  "merchant-changes": MerchantChangesTab,
  stores: StoresTab,
  onboardings: OnboardingsTab,
  "merchant-members": MembersTab,
  "association-repairs": RepairsTab,
  orders: OrdersTab,
  exceptions: ExceptionsTab,
  "refund-reviews": RefundReviewsTab,
  terminals: TerminalsTab,
  // 结算
  "channel-bills": ChannelBillsTab,
  "recon-diffs": ReconDiffsTab,
};

function PaymentCenterInner() {
  const allow = useCan();
  const { locale } = useI18n();
  const c = useCopy(PAY_CENTER_COPY);
  const label = React.useCallback((v: { zh: string; en: string }) => (locale === "en" ? v.en : locale === "zh-TW" ? toTraditional(v.zh) : v.zh), [locale]);
  const router = useRouter();
  const permitted = PAY_CENTER_TABS.filter((t) => allow(t.perm)).map((t) => t.key).join(",");
  // 引用要稳定：usePageTab 以 tabs 为依赖做回落校正，每次渲染一个新数组会反复触发
  const tabs = React.useMemo(() => PAY_CENTER_TABS.filter((t) => permitted.split(",").includes(t.key))
    .map((t) => ({ key: t.key, section: t.section, label: label(t), group: label(PAY_CENTER_GROUP_LABEL[t.group]) })), [permitted, label]);
  // 下架页签的旧书签转到承接页（§4）；没有承接页的按无权页签回落
  const search = useSearchParams();
  const moved = REMOVED_TAB_REDIRECT[search.get("tab") ?? ""];
  React.useEffect(() => { if (moved) router.replace(payCenterHref(moved)); }, [moved, router]);
  // 读页签走 usePageTab（无权或缺省时回落到第一个有权的）；名字不回 nav.ts 取 —— 见 center-tabs.ts 的说明。
  // 切页签不用它的 setter：那会保留 ?action=&id=，把上一个页签的抽屉带进新页签。改为换到干净的地址。
  const [tab] = usePageTab(tabs);
  const active = tabs.find((t) => t.key === tab)?.key as PayCenterTabKey | undefined;

  if (!active) {
    return (
      <div>
        <TabHeader tabs={[{ key: "none", label: c.pageTitle }]} value="none" onChange={() => {}} />
        <EmptyState title={c.noTabAccess} />
      </div>
    );
  }
  // 三个一级入口（支付设置 / 收单业务 / 结算）共用这一页：页头只列当前页签所在入口的页签
  const section = tabs.find((t) => t.key === active)!.section;
  const sectionTabs = tabs.filter((t) => t.section === section);
  const tabHeader = <TabHeader tabs={sectionTabs} value={active} onChange={(k) => router.replace(payCenterHref(k as PayCenterTabKey))} />;
  const Tab = TAB_COMPONENT[active];
  return <Tab key={active} header={tabHeader} />;
}
