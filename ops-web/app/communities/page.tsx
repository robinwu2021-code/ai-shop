"use client";

// 社区与网点（矩阵 P-2.1 社区网格 / P-2.2 自提点）。
//
// 本文件只管页签、权限判断与挂载；列表、筛选、弹窗都在各自的 *-tab.tsx 里。
import { Suspense } from "react";
import { useCopy } from "@/lib/use-copy";
import { COMMUNITIES_COPY } from "./copy";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { useCan } from "@/lib/use-can";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { TabHeader } from "@/components/ui/tab-header";
import { GridTab } from "./grid-tab";
import { PickupsTab } from "./pickups-tab";
import { NeighborTab } from "./neighbor-tab";
import { ApplyTab } from "./apply-tab";
import { RegionTab } from "./region-tab";
import { HealthTab } from "./health-tab";
import { PlacesTab } from "./places-tab";
import { DistributionTab } from "./distribution-tab";

const TAB_KEYS = ["grid", "pickups", "neighbor", "applies", "regions", "health", "distribution", "places"] as const;

export default function CommunitiesPage() {
  return <Suspense fallback={null}><CommunitiesInner /></Suspense>;
}

function CommunitiesInner() {
  const cp = useCopy(COMMUNITIES_COPY);
  const tabs = useNavTabs("/communities", TAB_KEYS);
  const allow = useCan();
  const [tab, setTab] = usePageTab(tabs);

  const canEditCommunity = allow("community:community:update");
  const canEditPickup = allow("community:pickup:update");
  // 区划按自己的码判，不复用 community:community:update ——
  // 改一个区划节点影响所有按区覆盖的商家，与改一个社区不是一回事
  const canEditRegion = allow("community:region:update");

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      {tab === "grid" && (
        <>
          {!canEditCommunity && <ReadOnlyNotice what={cp.readOnlyCommunityWhat} perm="community:community:update" note={cp.readOnlyCommunityNote} className="mb-3" />}
          <GridTab c={cp} canEdit={canEditCommunity} />
        </>
      )}

      {(tab === "pickups" || tab === "neighbor") && !canEditPickup && (
        <ReadOnlyNotice what={cp.readOnlyPickupWhat} perm="community:pickup:update" note={cp.readOnlyPickupNote} className="mb-3" />
      )}
      {tab === "pickups" && <PickupsTab c={cp} canEdit={canEditPickup} />}
      {tab === "neighbor" && <NeighborTab c={cp} canEdit={canEditPickup} />}

      {tab === "applies" && (
        <>
          {!canEditCommunity && <ReadOnlyNotice what={cp.readOnlyApplyWhat} perm="community:community:update" note={cp.readOnlyApplyNote} className="mb-3" />}
          <ApplyTab c={cp} canDecide={canEditCommunity} />
        </>
      )}

      {tab === "regions" && (
        <>
          {!canEditRegion && <ReadOnlyNotice what={cp.readOnlyRegionWhat} perm="community:region:update" note={cp.readOnlyRegionNote} className="mb-3" />}
          <RegionTab c={cp} canDecide={canEditRegion} />
        </>
      )}

      {/* 坐标健康度：只读，判 community:community:read（与社区网格同一码） */}
      {tab === "health" && <HealthTab enabled />}
      {tab === "places" && <PlacesTab enabled />}
      {tab === "distribution" && <DistributionTab enabled />}
    </div>
  );
}
