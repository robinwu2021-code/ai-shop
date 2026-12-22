"use client";

// 会员与人档（P8 · O1–O7）。
//
// **这一页的定位是「跨商家」**，而不是「更强的商家会员页」：
// 商家看自己那一份，运营要回答的是「这个人是谁家的会员」。
//
// 券与活动的敞口**不在这里** —— 它们挂在营销页（权限码是 marketing:*），
// 混在一页会让看会员的人顺带拿到营销的入口。
//
// 本页只管页签、权限判断与挂载；内容在各自的 *-tab.tsx 里。
import { Suspense, useState } from "react";
import { useCopy } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { TabHeader } from "@/components/ui/tab-header";
import { MEMBERS_COPY } from "./copy";
import { MembersTab } from "./members-tab";
import { PersonsTab } from "./persons-tab";
import { ReachTab } from "./reach-tab";

const TAB_KEYS = ["members", "persons", "reach"] as const;

export default function MembersPage() {
  return <Suspense fallback={null}><MembersInner /></Suspense>;
}

function MembersInner() {
  const c = useCopy(MEMBERS_COPY);
  const tabs = useNavTabs("/members", TAB_KEYS);
  /** 只用来把名单里点中的那个人带到「人档」；手动换页签时清掉 */
  const [picked, setPicked] = useState("");
  const [tab, setTab] = usePageTab(tabs, () => setPicked(""));
  const can = useCan();

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />
      {/* 先切页签再记人：切页签会把上一次点中的人清掉 */}
      {tab === "members" && <MembersTab c={c} onOpenPerson={(no) => { setTab("persons"); setPicked(no); }} />}
      {tab === "persons" && <PersonsTab c={c} canReveal={can("member:phone:reveal")} initialPersonNo={picked} />}
      {tab === "reach" && <ReachTab c={c} />}
    </div>
  );
}
