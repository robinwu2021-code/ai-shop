"use client";

// 评价治理（矩阵 P-13.1）：只管页签、权限与挂载。
import { Suspense } from "react";
import { useCopy } from "@/lib/use-copy";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { useCan } from "@/lib/use-can";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { TabHeader } from "@/components/ui/tab-header";
import { REVIEWS_COPY } from "./copy";
import { ReviewTab } from "./review-tab";
import { AppealTab } from "./appeal-tab";
import { ScoreTab } from "./score-tab";

const TAB_KEYS = ["audit", "appeals", "score"] as const;

export default function ReviewsPage() {
  return <Suspense fallback={null}><ReviewsInner /></Suspense>;
}

function ReviewsInner() {
  const c = useCopy(REVIEWS_COPY);
  const tabs = useNavTabs("/reviews", TAB_KEYS);
  const allow = useCan();
  const [tab, setTab] = usePageTab(tabs);
  const canAudit = allow("review:review:audit");

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      {tab !== "score" && !canAudit && (
        <ReadOnlyNotice what={c.readOnlyWhat} perm="review:review:audit" note={c.readOnlyNote} className="mb-3" />
      )}

      {tab === "audit" && <ReviewTab c={c} canAudit={canAudit} />}
      {tab === "appeals" && <AppealTab c={c} canAudit={canAudit} />}
      {tab === "score" && <ScoreTab c={c} canEdit={allow("review:score:update")} />}
    </div>
  );
}
