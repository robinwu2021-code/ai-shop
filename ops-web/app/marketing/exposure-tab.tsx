"use client";

// 券与活动的**敞口**（P8 · O5–O6）。
//
// 这两张表看的不是「有哪些券」，而是**「哪些会失控」**：谁家的券没设预算、
// 不限量、单张优惠过大、限量快用完。商家自己看不出来 —— 他只看得到他那一张；
// 跨商家排在一起才看得见。
//
// 挂在营销页而不是会员页：它们是营销的事，权限码也是 marketing:*。
// （nav 里那两条深链指向 /members?tab=…，但页面在这儿 —— 见 nav.ts 的注释。）
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { money } from "@/lib/utils";
import { Badge } from "@/components/ui/badge";
import { RowActions } from "@/components/ui/dropdown-menu";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Notice } from "@/components/ui/notice";
import type { OpsPromoActivity, OpsPromoCoupon } from "@/lib/types";
import type { MarketingCopy } from "./copy";

export function ExposureTab({ c, kind, canStop }: {
  c: MarketingCopy;
  kind: "coupons" | "activities";
  canStop: boolean;
}) {
  const qc = useQueryClient();

  const coupons = useQuery({
    queryKey: ["ops-promo-coupons"],
    queryFn: () => api.listOpsPromoCoupons(),
    enabled: kind === "coupons",
  });
  const activities = useQuery({
    queryKey: ["ops-promo-activities"],
    queryFn: () => api.listOpsPromoActivities(),
    enabled: kind === "activities",
  });

  const stop = useMutation({
    mutationFn: ({ no, reason }: { no: string; reason: string }) =>
      api.stopOpsActivity(no, reason),
    onSuccess: () => {
      notify.success(c.exposureStopDone);
      void qc.invalidateQueries({ queryKey: ["ops-promo-activities"] });
    },
    onError: (e: Error) => notify.error(e.message),
  });

  /** 停一个商家的活动：原因必填且商家可见 —— 不给理由的话，商家看到的是「我的活动莫名其妙没了」 */
  const { confirm, dialog } = useConfirm();
  const askStop = (x: OpsPromoActivity) => void confirm({
    title: fill(c.exposureStopTitle, { name: x.name }),
    desc: x.entityName,
    danger: true, confirmText: c.exposureStop,
    requireReason: true, reasonHint: c.exposureStopReason,
    action: (reason) => {
      if (reason.length < 4) { notify.error(c.exposureStopReason); return Promise.reject(new Error(c.exposureStopReason)); }
      return stop.mutateAsync({ no: x.activityNo, reason });
    },
  });

  const flags = (list: string[]) => (
    <div className="flex flex-wrap gap-1">
      {list.map((f) => (
        <Badge key={f} tone="danger">
          {(c as unknown as Record<string, string>)["flag_" + f] ?? f}
        </Badge>
      ))}
    </div>
  );

  const couponCols: Column<OpsPromoCoupon>[] = [
    { header: c.exposureTitle, cell: (x) => x.title },
    { header: c.exposureEntity, cell: (x) => x.entityName },
    { header: c.exposureIssued, numeric: true,
      cell: (x) => `${x.receivedCount} / ${x.totalCount ?? c.exposureUnlimited}` },
    // 金额两列同样是数字列。/dev/pages 只报了上面那一列 —— 因为「未设」「不限」
    // 混在值里，整列就不再"全是数字"，规则的 every() 判不出来。规则的盲区不等于这里没问题
    { header: c.exposureBudget, numeric: true,
      cell: (x) => (x.budgetMinor ? money(x.budgetMinor) : c.exposureNone) },
    { header: c.exposureMax, numeric: true,
      cell: (x) => (x.maxExposureMinor == null ? c.exposureUnlimited : money(x.maxExposureMinor)) },
    { header: c.exposureFlags, cell: (x) => flags(x.flags) },
  ];

  const activityCols: Column<OpsPromoActivity>[] = [
    { header: c.exposureActivity, cell: (x) => x.name },
    { header: c.exposureEntity, cell: (x) => x.entityName },
    { header: c.exposureSchedule, cell: (x) => x.scheduleType },
    // 关单退回的份数补在「已用」旁边（P4）：已用只算成交的，这个数说明曾经被占过多少
    { header: c.exposureQuota, cell: (x) => (
      <div>
        <div>{x.quota == null ? c.exposureUnlimited : `${x.quotaUsed} / ${x.quota}`}</div>
        {x.quotaReleased ? (
          <div className="txt-caption text-muted-foreground">
            {c.exposureReleased.replace("{n}", String(x.quotaReleased))}
          </div>
        ) : null}
      </div>
    ) },
    // 0 条受众 = 对所有人生效。**这一列必须显示** ——
    // 「给所有人」与「没设置」在库里长得一样，含义差很远
    { header: c.exposureAudience, cell: (x) => (x.audienceCount === 0 ? c.exposureAudienceAll : String(x.audienceCount)) },
    { header: c.exposureFlags, cell: (x) => flags(x.flags) },
    { header: c.colActions, cell: (x) => (
      <RowActions actions={[
        canStop && x.status === "RUNNING" && { label: c.exposureStop, danger: true, onSelect: () => askStop(x) },
      ]} />
    ) },
  ];

  return (
    <div className="space-y-3">
      <Notice>{kind === "coupons" ? c.exposureCouponHint : c.exposureActivityHint}</Notice>
      {kind === "coupons"
        ? <DataTable columns={couponCols} rows={coupons.data ?? []} rowKey={(x) => x.couponNo} loading={coupons.isLoading} error={coupons.error} onRetry={() => coupons.refetch()} empty={c.exposureCouponEmpty} />
        : <DataTable columns={activityCols} rows={activities.data ?? []} rowKey={(x) => x.activityNo} loading={activities.isLoading} error={activities.error} onRetry={() => activities.refetch()} empty={c.exposureActivityEmpty} />}
      {dialog}
    </div>
  );
}
