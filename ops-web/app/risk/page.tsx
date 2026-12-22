"use client";

// 风控（矩阵 P-16.2）：只管页签、权限与挂载。
import { Suspense } from "react";
import { useCopy } from "@/lib/use-copy";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { useCan } from "@/lib/use-can";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { TabHeader } from "@/components/ui/tab-header";
import { RISK_COPY } from "./copy";
import { EventTab } from "./event-tab";
import { BlacklistTab } from "./blacklist-tab";
import { RuleTab } from "./rule-tab";

const TAB_KEYS = ["events", "blacklist", "rules"] as const;

export default function RiskPage() {
  return <Suspense fallback={null}><RiskInner /></Suspense>;
}

function RiskInner() {
  const c = useCopy(RISK_COPY);
  const tabs = useNavTabs("/risk", TAB_KEYS);
  const allow = useCan();
  const [tab, setTab] = usePageTab(tabs);
  const canBlacklist = allow("risk:blacklist:update");
  // 事件处置走 POST /ops/risk-events/{no}/decide，后端判 risk:event:handle（不是黑名单码）
  const canHandleEvent = allow("risk:event:handle");

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      {tab === "events" && !canHandleEvent && (
        <ReadOnlyNotice what={c.readOnlyWhat} perm="risk:event:handle" note={c.readOnlyNote} className="mb-3" />
      )}
      {tab === "blacklist" && !canBlacklist && (
        <ReadOnlyNotice what={c.readOnlyWhat} perm="risk:blacklist:update" note={c.readOnlyNote} className="mb-3" />
      )}

      {tab === "events" && <EventTab c={c} canHandle={canHandleEvent} />}
      {tab === "blacklist" && <BlacklistTab c={c} canBlacklist={canBlacklist} />}
      {tab === "rules" && <RuleTab c={c} canUpdate={allow("risk:rule:update")} />}
    </div>
  );
}
