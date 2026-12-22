"use client";

// 平台活动（原型 s29 · 详细设计 §1.6）。
//
// 规则部分与商家活动**同一个模型**：玩法、门槛、减多少、活动时间。
// 多出来的只有三样 —— **出资**（全额 / 一半 / 不出）、**预算**、**报名门槛**。
// 发布之后商家已经照着这套规则报名、算过「最多承担」：后端只放开报名截止与预算，这里同样只放开这两项。
//
// 现只收减钱类玩法（满减 / 满件减 / 立减）：改单价类（秒杀 / 特价）的平台补贴要跟着单价走，
// 算价那一侧还没有把它落进平台出资 —— 放出去的话平台那份钱没人记账。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { money } from "@/lib/utils";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Notice } from "@/components/ui/notice";
import { Toolbar } from "@/components/ui/toolbar";
import type { OpsPlatformActivity } from "@/lib/types";
import type { MarketingCopy } from "./copy";
import { PlatformAdjustDialog, PlatformDraftDrawer, day, shareLabel, toForm, useSavePlatform } from "./platform-forms";

type Action = { kind: "create" } | { kind: "edit" | "adjust"; activity: OpsPlatformActivity };

export function ruleText(c: MarketingCopy, a: Pick<OpsPlatformActivity, "triggerType" | "triggerAmountMinor" | "triggerQty" | "benefitAmountMinor">): string {
  const n = money(a.benefitAmountMinor ?? 0);
  if (a.triggerType === "AMOUNT") return fill(c.platformRuleAmount, { m: money(a.triggerAmountMinor ?? 0), n });
  if (a.triggerType === "QTY") return fill(c.platformRuleQty, { m: String(a.triggerQty ?? 0), n });
  return fill(c.platformRuleAny, { n });
}

export function PlatformTab({ c, canEdit }: { c: MarketingCopy; canEdit: boolean }) {
  const [action, setAction] = useState<Action | null>(null);
  const close = () => setAction(null);
  const acts = useQuery({ queryKey: ["platform-activities"], queryFn: () => api.listPlatformActivities() });

  /** 发布之后规则就锁了，所以单独一步确认，不与「存草稿」并排 */
  const publish = useSavePlatform(c);
  const { confirm, dialog } = useConfirm();
  const askPublish = (a: OpsPlatformActivity) => void confirm({
    title: fill(c.platformPublishTitle, { name: a.name }),
    desc: c.platformPublishDesc,
    confirmText: c.platformPublish,
    action: () => publish.mutateAsync({ f: toForm(a), publish: true }),
  });

  const cols: Column<OpsPlatformActivity>[] = [
    { header: c.platformColName, cell: (a) => a.name },
    { header: c.platformColRule, cell: (a) => ruleText(c, a) },
    { header: c.platformColTime, cell: (a) => `${day(a.startAt)} ~ ${day(a.endAt)}` },
    { header: c.platformColDeadline, cell: (a) => day(a.enrollDeadline) },
    { header: c.platformColShare, cell: (a) => shareLabel(c, a.platformShareBp) },
    { header: c.platformColBudget, numeric: true,
      cell: (a) => (a.budgetMinor == null ? "—" : `${money(a.reservedMinor)} / ${money(a.budgetMinor)}`) },
    { header: c.platformColEnroll, cell: (a) => fill(c.platformEnrollCounts, { s: String(a.submitted), a: String(a.approved), r: String(a.rejected) }) },
    { header: c.platformColStatus, cell: (a) => (
      <Badge tone={a.status === "RUNNING" ? "success" : a.status === "DRAFT" ? "default" : "muted"}>
        {(c as unknown as Record<string, string>)["platformStatus_" + a.status] ?? a.status}
      </Badge>
    ) },
    { header: c.colActions, cell: (a) => (canEdit && a.status !== "ENDED" ? (
      <div className="flex items-center gap-2">
        {a.status === "DRAFT" ? (
          <>
            <Button size="sm" variant="ghost" onClick={() => setAction({ kind: "edit", activity: a })}>{c.actionEdit}</Button>
            <Button size="sm" variant="ghost" onClick={() => askPublish(a)}>{c.platformPublish}</Button>
          </>
        ) : (
          <Button size="sm" variant="ghost" onClick={() => setAction({ kind: "adjust", activity: a })}>{c.platformAdjust}</Button>
        )}
      </div>
    ) : null) },
  ];

  return (
    <>
      <Notice className="mb-3">{c.platformNotice}</Notice>
      <Toolbar onAdd={() => setAction({ kind: "create" })} addLabel={c.platformNew} canAdd={canEdit} />
      <DataTable columns={cols} rows={acts.data ?? []} rowKey={(a) => a.activityNo}
        loading={acts.isLoading} error={acts.error} onRetry={() => acts.refetch()} empty={c.platformEmpty} />

      {action?.kind === "create" && <PlatformDraftDrawer c={c} activity={null} onClose={close} />}
      {action?.kind === "edit" && <PlatformDraftDrawer c={c} activity={action.activity} onClose={close} />}
      {action?.kind === "adjust" && <PlatformAdjustDialog c={c} activity={action.activity} onClose={close} />}
      {dialog}
    </>
  );
}
