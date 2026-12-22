"use client";

// 商家提报的新社区（ADR-013 阶段三）。
//
// 这一屏补的是一条**死路**：商家开在平台还没开的小区里，覆盖项只能从已有社区里勾，
// 而「让平台加一个小区」此前没有任何入口 —— 只能找 BD 口头说，说完没人知道进展。
//
// 裁决面上最要紧的两件事：
//   1. **地址要显眼** —— 运营真正要判断的是「这是不是已有社区的另一个叫法」，
//      而重名小区在同一个城市里就有好几个。判错的后果是建出两个同名社区，
//      商家勾选时分不清该勾哪个；
//   2. **通过时要挂区划** —— 不挂的话这个新社区在任何「按区覆盖」里都出不来，
//      而界面上它看起来完全正常。所以这里默认带上商家填的，且允许运营改。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fmtTime } from "@/lib/utils";
import type { CommunityApply } from "@/lib/types";
import { usePaging } from "@/lib/use-paging";
import { type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { FilterSelect } from "@/components/ui/filter-select";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { RowActions } from "@/components/ui/dropdown-menu";
import { PagedTable } from "@/components/ui/paged-table";
import { ApplyApproveDialog, ApplyRejectDialog, CoordsNotice } from "./apply-decide-dialogs";
import { ApplyMap } from "./apply-map";
import type { COMMUNITIES_COPY } from "./copy";

type Copy = (typeof COMMUNITIES_COPY)["zh"];

const useApplyStatusMap = (c: Copy): StatusMap<CommunityApply["status"]> => ({
  PENDING: { label: c.apPending, tone: "warning" },
  APPROVED: { label: c.apApproved, tone: "success" },
  REJECTED: { label: c.apRejected, tone: "muted" },
});

export function ApplyTab({ c, canDecide }: { c: Copy; canDecide: boolean }) {
  const statusMap = useApplyStatusMap(c);
  // 默认只看待审：这是个队列，历史是次要视图
  const [status, setStatus] = useState("PENDING");
  const { page, setPage, size, setSize } = usePaging();
  const [current, setCurrent] = useState<CommunityApply | null>(null);
  /** 正在做的决定：从操作列或详情底栏打开，一次只开一个 */
  const [action, setAction] = useState<{ kind: "approve" | "reject"; apply: CommunityApply } | null>(null);
  const decidable = (a: CommunityApply) => canDecide && a.status === "PENDING";

  const q = { status, page, size };
  const list = useQuery({
    queryKey: ["communityApplies", q],
    queryFn: () => api.listCommunityApplies(q),
  });

  const columns: Column<CommunityApply>[] = [
    {
      header: c.colApplyName,
      cell: (a) => (
        <span className="flex items-center gap-2">
          <button className="focus-ring link" onClick={() => setCurrent(a)}>{a.name}</button>
          {/* 聚落模型：裁决的人要一眼看出这是村还是小区 —— 村多半带官方码可查重 */}
          <Badge tone={a.kind === "VILLAGE" ? "info" : "muted"}>
            {a.kind === "VILLAGE" ? c.apKindVillage : c.apKindEstate}
          </Badge>
        </span>
      ),
    },
    { header: c.colApplyMerchant, cell: (a) => a.merchantName },
    // 地址就是判据本身，所以进列表而不是只在详情里
    { header: c.colApplyAddress, cell: (a) => <span className="line-clamp-1 text-muted-foreground">{a.address || c.applyNoValue}</span> },
    { header: c.colApplyRegion, cell: (a) => a.regionPath ?? c.applyNoValue },
    { header: c.colApplyStatus, cell: (a) => <StatusBadge value={a.status} map={statusMap} /> },
    { header: c.colApplyTime, cell: (a) => fmtTime(a.submittedAt) },
    {
      header: c.colActions,
      cell: (a) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setCurrent(a)}>{c.applyView}</Button>
          {decidable(a) && (
            <Button size="sm" variant="ghost" onClick={() => setAction({ kind: "approve", apply: a })}>{c.btnApplyPass}</Button>
          )}
          <RowActions actions={[
            decidable(a) && { label: c.btnApplyReject, danger: true, onSelect: () => setAction({ kind: "reject", apply: a }) },
          ]} />
        </div>
      ),
    },
  ];

  return (
    <>
      <Toolbar>
        <FilterSelect
          aria-label={c.filterApplyStatus}
          value={status}
          onChange={(v) => { setStatus(v || "ALL"); setPage(1); }}
          options={statusMap}
          allLabel={c.filterApplyStatusAll}
        />
      </Toolbar>

      <PagedTable
        query={list}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={list.isLoading}
        columns={columns}
        rowKey={(a) => a.applyNo}
        empty={c.emptyApply}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current?.name ?? ""}
        desc={current ? statusMap[current.status].label : undefined}
        width="w-[520px]"
        footer={
          current && decidable(current) ? (
            <>
              <Button variant="outline" onClick={() => setAction({ kind: "reject", apply: current })}>{c.btnApplyReject}</Button>
              <Button onClick={() => setAction({ kind: "approve", apply: current })}>{c.btnApplyPass}</Button>
            </>
          ) : null
        }
      >
        {current && (
          <div>
            <DrawerSection first title={c.secApplyWhat}>
              <FieldGrid>
                <Field className="mb-3" label={c.colApplyMerchant}>{current.merchantName}</Field>
                <Field className="mb-3" label={c.colApplyTime}>{fmtTime(current.submittedAt)}</Field>
              </FieldGrid>
              <Field className="mb-3" label={c.colApplyAddress}>{current.address || c.applyNoValue}</Field>
              {current.originCode && (
                <Field className="mb-3" label={c.apOrigin}>
                  <span className="font-mono">{current.originCode}</span>
                </Field>
              )}
              {/* 坐标要给出具体值：只说「有定位」的话，落点偏到隔壁区也看不出来 */}
              {current.latE6 != null && current.lngE6 != null && (
                <Field className="mb-2" label={c.fieldApplyCoords}>
                  <span className="font-mono">
                    {(current.latE6 / 1e6).toFixed(6)}, {(current.lngE6 / 1e6).toFixed(6)}
                  </span>
                </Field>
              )}
              <CoordsNotice c={c} apply={current} />
              {/* 驳回多半是因为「这就是已有的那个小区」，所以详情里也要看得到附近的聚落 */}
              {current.status === "PENDING" && (
                <ApplyMap
                  c={c}
                  latE6={current.latE6 ?? current.fallbackLatE6}
                  lngE6={current.lngE6 ?? current.fallbackLngE6}
                  name={current.name}
                />
              )}
              <Field className="mb-0" label={c.fieldApplyNote}>{current.note || c.applyNoValue}</Field>
              <p className="mt-2 txt-caption text-muted-foreground">{c.applyDupHint}</p>
            </DrawerSection>

            {current.status === "APPROVED" && (
              <DrawerSection title={c.secApplyResult}>
                <Field className="mb-0" label={c.fieldApplyCommunity}>{current.communityNo}</Field>
              </DrawerSection>
            )}
            {current.status === "REJECTED" && (
              <DrawerSection title={c.secApplyResult}>
                <Field className="mb-0" label={c.fieldApplyReason}>{current.reason}</Field>
              </DrawerSection>
            )}
          </div>
        )}
      </Drawer>

      {action?.kind === "approve" && (
        <ApplyApproveDialog c={c} apply={action.apply} onClose={() => setAction(null)} onDone={() => { setAction(null); setCurrent(null); }} />
      )}
      {action?.kind === "reject" && (
        <ApplyRejectDialog c={c} apply={action.apply} onClose={() => setAction(null)} onDone={() => { setAction(null); setCurrent(null); }} />
      )}
    </>
  );
}
