"use client";

// 增长与归因（矩阵 P-9）。归因链路同时是风控识别异常裂变的数据源 ——
// 「同设备批量注册后互相邀请」正是从这条链路上看出来的（见 /risk）。
// 本页只管页签、权限判断与挂载；内容在各自的 *-tab.tsx 里。
import { Suspense } from "react";
import { useCopy } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { TabHeader } from "@/components/ui/tab-header";
import { GROWTH_COPY } from "./copy";
import { FissionTab } from "./fission-tab";
import { RuleTab } from "./rule-tab";
import { TracesTab } from "./traces-tab";

const TAB_KEYS = ["rule", "traces", "fission"] as const;

export default function GrowthPage() {
  return <Suspense fallback={null}><GrowthInner /></Suspense>;
}

function GrowthInner() {
  const c = useCopy(GROWTH_COPY);
  const tabs = useNavTabs("/growth", TAB_KEYS);
  const [tab, setTab] = usePageTab(tabs);
  const allow = useCan();

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      {/* 归因规则保存走 POST /ops/attribution-rule，后端判 growth:attribution:update（与邀请有礼的 fission:update 分开） */}
      {tab === "rule" && <RuleTab c={c} canEdit={allow("growth:attribution:update")} />}
      {tab === "traces" && (
        <>
          {!allow("growth:attribution:read") && <ReadOnlyNotice what={c.tracesReadOnlyWhat} perm="growth:attribution:read" className="mb-3" />}
          <TracesTab c={c} />
        </>
      )}
      {tab === "fission" && <FissionTab c={c} canEdit={allow("growth:fission:update")} />}
    </div>
  );
}
