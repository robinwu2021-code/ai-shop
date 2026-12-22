"use client";

// 定时任务（矩阵 P-17.1「运行配置」）。任务表与动作在 jobs-tab.tsx，这里只有页头与权限判断。
import { useCan } from "@/lib/use-can";
import { useCopy } from "@/lib/use-copy";
import { useNavTabs } from "@/lib/use-page-tab";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { TabHeader } from "@/components/ui/tab-header";
import { JobsTab } from "./jobs-tab";
import { JOBS_COPY } from "./copy";

const MANAGE = "system:job:manage";

// 单 tab 也走 TabHeader：这一页此前**一个页头件都没有**，直接从 HelpNote 起头 ——
// 21 个业务域里唯一的一个。旧闸门判的是「用了 PageTitle 却没用 TabHeader」，
// 两个都没用的反而穿过去了。规范里页头只有一种，这里补齐。
const TAB_KEYS = ["jobs"] as const;

export default function JobsPage() {
  const c = useCopy(JOBS_COPY);
  const tabs = useNavTabs("/jobs", TAB_KEYS);
  const canManage = useCan()(MANAGE);
  return (
    <div className="space-y-4">
      <TabHeader tabs={tabs} value={TAB_KEYS[0]} onChange={() => {}} desc={c.jobsHeaderDesc} />
      {!canManage && <ReadOnlyNotice what={c.jobsReadOnlyWhat} perm={MANAGE} note={c.jobsReadOnlyNote} />}
      <JobsTab c={c} canManage={canManage} />
    </div>
  );
}
