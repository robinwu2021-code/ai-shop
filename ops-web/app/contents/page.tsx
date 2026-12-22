"use client";

// 素材中心（矩阵 P-15.1）：只管页签、权限与挂载。
import { Suspense } from "react";
import { useCopy } from "@/lib/use-copy";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { useCan } from "@/lib/use-can";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { TabHeader } from "@/components/ui/tab-header";
import { CONTENTS_COPY } from "./copy";
import { MaterialTab } from "./material-tab";
import { AuditTab } from "./audit-tab";
import { RankTab } from "./rank-tab";

const TAB_KEYS = ["materials", "audit", "rank"] as const;

export default function ContentsPage() {
  return <Suspense fallback={null}><ContentsInner /></Suspense>;
}

function ContentsInner() {
  const c = useCopy(CONTENTS_COPY);
  const tabs = useNavTabs("/contents", TAB_KEYS);
  const allow = useCan();
  const [tab, setTab] = usePageTab(tabs);
  const canEdit = allow("content:material:update");
  const canAudit = allow("content:material:audit");

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      {tab === "materials" && (
        <>
          {!canEdit && <ReadOnlyNotice what={c.readOnlyWhat} perm="content:material:update" note={c.readOnlyNote} className="mb-3" />}
          <MaterialTab c={c} canEdit={canEdit} />
        </>
      )}

      {tab === "audit" && (
        <>
          {!canAudit && <ReadOnlyNotice what={c.auditReadOnlyWhat} perm="content:material:audit" className="mb-3" />}
          <AuditTab c={c} canAudit={canAudit} />
        </>
      )}

      {tab === "rank" && (
        <>
          {!canEdit && <ReadOnlyNotice what={c.rankReadOnlyWhat} perm="content:material:update" className="mb-3" />}
          <RankTab c={c} canEdit={canEdit} />
        </>
      )}
    </div>
  );
}
