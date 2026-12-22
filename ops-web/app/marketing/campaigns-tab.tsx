"use client";

// 活动（矩阵 P-7.2）：**商家自建的活动**，读的是结算时实际算价的那一套（pmt_activity）。
//
// 这一页此前读的是旧表 mkt_campaign —— 算价早就不看它了，运营在这里看到的、停掉的，
// 都不是顾客结算时真正生效的活动（TDD-旧活动接口下线）。现在与「活动敞口」读同一个接口，
// 两页只是看法不同：这里按「有哪些活动、什么时候、哪些商品」看，敞口按「哪些会失控」看。
//
// 平台对商家活动只有一个动作：强制停止。停了就是终态，不能恢复 —— 所以没有「暂停 / 恢复」；
// 也没有「归档」：归档会让算价跳过这场活动，等于一次不留原因的停止。
import { useMemo, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { fmtTime } from "@/lib/utils";
import type { OpsPromoActivity } from "@/lib/types";
import { opsActivityTypeOf } from "@/lib/ops-activity-type";
import { useOpsActivityScheduleMap, useOpsActivityStatusMap, useOpsActivityTypeMap } from "@/components/status";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { StatusBadge } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import type { MarketingCopy } from "./copy";

export function CampaignsTab({ c, canStop }: { c: MarketingCopy; canStop: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const typeMap = useOpsActivityTypeMap();
  const statusMap = useOpsActivityStatusMap();
  const scheduleMap = useOpsActivityScheduleMap();
  const [keyword, setKeyword] = useState("");
  const [type, setType] = useState("");
  const [status, setStatus] = useState("");

  // 与「活动敞口」同一个 queryKey：在哪一页停掉的，另一页都跟着刷新
  const list = useQuery({ queryKey: ["ops-promo-activities"], queryFn: () => api.listOpsPromoActivities() });

  const stop = useMutation({
    mutationFn: (v: { no: string; reason: string }) => api.stopOpsActivity(v.no, v.reason),
    onSuccess: () => {
      notify.success(c.exposureStopDone);
      void qc.invalidateQueries({ queryKey: ["ops-promo-activities"] });
    },
    onError: (e: Error) => notify.error(e.message),
  });

  /** 原因必填且商家看得见；后端同样要求至少四个字，这里先挡一次免得白跑一趟 */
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

  // 接口一次给全量（不分页），筛选在页面里做
  const rows = useMemo(() => {
    const kw = keyword.trim().toLowerCase();
    return (list.data ?? []).filter((x) =>
      (!kw || [x.documentNo, x.activityNo, x.name, x.entityName].some((s) => s?.toLowerCase().includes(kw)))
      && (!type || opsActivityTypeOf(x) === type)
      && (!status || x.status === status));
  }, [list.data, keyword, type, status]);

  /** 圈了商品就说几件，圈了类目就说几个类目，都没圈 = 全部商品 */
  const scope = (x: OpsPromoActivity) => {
    const parts = [
      x.goodsCount ? fill(c.scopeGoodsCount, { n: x.goodsCount }) : "",
      x.categoryCount ? fill(c.scopeCategoryCount, { n: x.categoryCount }) : "",
    ].filter(Boolean);
    return parts.length ? parts.join(" · ") : c.scopeAllGoods;
  };

  const columns: Column<OpsPromoActivity>[] = [
    { header: c.colCampaignNo, cell: (x) => x.documentNo ?? "—", numeric: true, align: "start" },
    { header: c.colName, cell: (x) => x.name },
    { header: c.colMerchant, cell: (x) => x.entityName },
    { header: c.colType, cell: (x) => {
      const k = opsActivityTypeOf(x);
      return k ? <StatusBadge map={typeMap} value={k} /> : "—";
    } },
    // 长期、周期活动没有起止时间，显示排期方式
    { header: c.colRange, cell: (x) => (x.startAt || x.endAt
      ? `${fmtTime(x.startAt)} ~ ${fmtTime(x.endAt)}`
      : <StatusBadge map={scheduleMap} value={x.scheduleType} />) },
    { header: c.colScope, cell: scope },
    { header: c.colStatus, cell: (x) => <StatusBadge map={statusMap} value={x.status} /> },
    {
      header: c.colActions,
      // 草稿还没生效、已结束的没有「停」这回事：只有进行中与商家自己暂停的能停
      cell: (x) => (
        <RowActions actions={[
          canStop && (x.status === "RUNNING" || x.status === "PAUSED")
            && { label: c.exposureStop, danger: true, onSelect: () => askStop(x) },
        ]} />
      ),
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={setKeyword} searchPlaceholder={c.searchCampaigns}>
        <FilterSelect aria-label={c.filterCampaignType} value={type} onChange={setType} options={typeMap} allLabel={c.filterCampaignTypeAll} />
        <FilterSelect aria-label={c.filterStatus} value={status} onChange={setStatus} options={statusMap} allLabel={c.filterStatusAll} />
      </Toolbar>
      <DataTable
        columns={columns} rows={rows} rowKey={(x) => x.activityNo}
        loading={list.isLoading} error={list.error} onRetry={() => list.refetch()} empty={c.emptyCampaigns}
      />
      {dialog}
    </>
  );
}
