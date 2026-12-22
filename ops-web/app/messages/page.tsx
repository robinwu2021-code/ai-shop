"use client";

// 消息与客服（矩阵 P-14）。
// 本页只管页签、权限判断与挂载；每个菜单项的列表与弹窗在各自的 *-tab.tsx 里。
import { Suspense } from "react";
import { useCopy } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { TabHeader } from "@/components/ui/tab-header";
import { MESSAGES_COPY } from "./copy";
import { BroadcastTab } from "./broadcast-tab";
import { ChannelOverviewTab } from "./channel-overview-tab";
import { ChannelTab } from "./channel-tab";
import { FaqTab } from "./faq-tab";
import { InappTab } from "./inapp-tab";
import { NotifyLogTab } from "./notify-log-tab";
import { RoutingTab } from "./routing-tab";
import { TicketsTab } from "./tickets-tab";

/*
 * 触达按通道拆 tab（TDD-运营端触达中心 §3.2）。**顺序即菜单顺序**。
 *
 * ⚠️ 原来的 "push" tab 指的是「模板 + 推送任务 + 频控」，与新加的 App 推送**通道**
 * 同名不同义。改名 "inapp"（它管的正是站内信模板与站内推送任务），
 * 通道那个叫 "apppush" —— 两个 push 并存迟早被人当成一回事。
 */
const TAB_KEYS = ["overview", "sms", "mail", "wxsub", "apppush", "inapp",
                  "tickets", "faq", "notifyLog", "broadcast", "routing"] as const;

export default function MessagesPage() {
  return <Suspense fallback={null}><MessagesInner /></Suspense>;
}

function MessagesInner() {
  const c = useCopy(MESSAGES_COPY);
  const tabs = useNavTabs("/messages", TAB_KEYS);
  const [tab, setTab] = usePageTab(tabs);
  const allow = useCan();
  // 发送记录里的测试发送也判它 —— 后端 /ops/notify-logs/test-send 用的是同一个码
  const canEditTemplate = allow("message:template:update");
  const canHandleTicket = allow("message:ticket:handle");

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      {tab === "overview" && <ChannelOverviewTab c={c} />}
      {tab === "sms" && <ChannelTab c={c} channel="SMS" canWrite={canEditTemplate} />}
      {tab === "mail" && <ChannelTab c={c} channel="MAIL" canWrite={canEditTemplate} />}
      {tab === "wxsub" && <ChannelTab c={c} channel="WXSUB" canWrite={canEditTemplate} />}
      {tab === "apppush" && <ChannelTab c={c} channel="PUSH" canWrite={canEditTemplate} />}
      {tab === "inapp" && <InappTab c={c} canEdit={canEditTemplate} />}
      {tab === "routing" && <RoutingTab c={c} canEdit={canEditTemplate} />}
      {tab === "notifyLog" && <NotifyLogTab c={c} canWrite={canEditTemplate} />}
      {tab === "broadcast" && <BroadcastTab c={c} />}

      {tab === "tickets" && (
        <>
          {!canHandleTicket && <ReadOnlyNotice what={c.ticketReadOnlyWhat} perm="message:ticket:handle" className="mb-3" />}
          <TicketsTab c={c} canHandle={canHandleTicket} />
        </>
      )}
      {tab === "faq" && <FaqTab c={c} canEdit={allow("message:faq:update")} />}
    </div>
  );
}
