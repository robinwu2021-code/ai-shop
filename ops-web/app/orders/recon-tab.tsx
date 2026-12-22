"use client";

// 支付对账差异：「收款核对」与「掉单补偿」是同一张差异表的两个视图。
//
// 「掉单补偿」就是对账差异里 CHANNEL_ONLY + 待处置的那个子集 ——
// 不另建实体：另建就有两份真相，且一定会不同步（与资金域的退款回退同一个道理）。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { usePaging } from "@/lib/use-paging";
import { fill } from "@/lib/use-copy";
import { fmtTime, money } from "@/lib/utils";
import type { ReconDiff, ReconDiffType, ReconStatus } from "@/lib/types";
import { type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { HelpNote } from "@/components/ui/help-note";
import { Notice } from "@/components/ui/notice";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { PagedTable } from "@/components/ui/paged-table";
import { ReconAxes } from "./recon-axes";
import { ReconResolveDialog } from "./recon-resolve-dialog";
import type { OrdersCopy } from "./copy";

/** 差异类型 → 徽标。三类的处置方式不同，颜色也要能一眼分开。 */
const useDiffTypeMap = (c: OrdersCopy): StatusMap<ReconDiffType> => ({
  CHANNEL_ONLY: { label: c.diffChannelOnly, tone: "danger" },
  PLATFORM_ONLY: { label: c.diffPlatformOnly, tone: "warning" },
  AMOUNT_DIFF: { label: c.diffAmount, tone: "info" },
  REFUND_ABNORMAL: { label: c.diffRefundAbnormal, tone: "danger" },
  REFUND_LATE_SUCCESS: { label: c.diffRefundLateSuccess, tone: "danger" },
  REFUND_CLOSED: { label: c.diffRefundClosed, tone: "warning" },
});

const useReconStatusMap = (c: OrdersCopy): StatusMap<ReconStatus> => ({
  PENDING: { label: c.reconOpen, tone: "warning" },
  RESOLVED: { label: c.reconResolved, tone: "success" },
  IGNORED: { label: c.reconIgnored, tone: "muted" },
});

export function ReconTab({ c, canPay, repair = false }: { c: OrdersCopy; canPay: boolean; repair?: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const diffTypeMap = useDiffTypeMap(c);
  const reconStatusMap = useReconStatusMap(c);
  const [keyword, setKeyword] = useState("");
  const [diffType, setDiffType] = useState("");
  const [reconStatus, setReconStatus] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [current, setCurrent] = useState<ReconDiff | null>(null);
  const [resolving, setResolving] = useState<ReconDiff | null>(null);

  const reconQ = {
    keyword, page, size,
    type: repair ? "CHANNEL_ONLY" : diffType,
    status: repair ? "PENDING" : reconStatus,
  };
  /*
   * 覆盖范围说明。**单独一个查询、不跟着列表走** ——
   * 后端把它做成独立端点的理由就是这个：列表是分页包，
   * 把说明挂在分页包上，翻到第二页时它就没了。
   *
   * ⚠️ 拿不到时**不显示提示条**（而不是显示一句写死的）：
   * 端上写死的话，后端接上渠道账单之后页面还在说「看不见」。
   */
  const coverage = useQuery({
    queryKey: ["recon-coverage"],
    queryFn: () => api.reconCoverage(),
  });

  const recon = useQuery({ queryKey: ["recon", reconQ], queryFn: () => api.listReconDiffs(reconQ) });

  const invalidate = () => qc.invalidateQueries({ queryKey: ["recon"] });
  const ignore = useMutation({
    mutationFn: (v: { diffNo: string; resolution: string }) => api.ignoreReconDiff(v),
    onSuccess: () => { invalidate(); setCurrent(null); notify.success(c.toastIgnored); },
  });
  const askIgnore = (d: ReconDiff) => confirm({
    title: fill(c.ignoreTitle, { no: d.diffNo }),
    requireReason: true, reasonHint: c.resolutionPlaceholder, confirmText: c.btnIgnore,
    action: (resolution) => ignore.mutateAsync({ diffNo: d.diffNo, resolution }),
  });
  const canDecide = (d: ReconDiff) => d.status === "PENDING" && canPay;

  const columns: Column<ReconDiff>[] = [
    { header: c.colDiffNo, cell: (d) => d.diffNo, numeric: true, align: "start" },
    { header: c.colBillDate, cell: (d) => d.billDate },
    { header: c.colChannel, cell: (d) => d.channel },
    { header: c.colDiffType, cell: (d) => <StatusBadge map={diffTypeMap} value={d.type} /> },
    { header: c.colChannelTxn, cell: (d) => d.channelTxnNo ?? c.none, numeric: true, align: "start" },
    { header: c.colSubOrderNo, cell: (d) => d.orderNo ?? c.none, numeric: true, align: "start" },
    { header: c.colChannelAmount, cell: (d) => money(d.channelAmount), numeric: true },
    { header: c.colPlatformAmount, cell: (d) => money(d.platformAmount), numeric: true },
    {
      header: c.colGap,
      numeric: true,
      // 差额是这张表的重点：0 与非 0 是两种性质，不能都渲染成灰数字
      cell: (d) => {
        const gap = d.channelAmount - d.platformAmount;
        return gap === 0 ? <span className="text-muted-foreground">{money(0)}</span> : <Badge tone="danger">{money(gap)}</Badge>;
      },
    },
    { header: c.colReconStatus, cell: (d) => <StatusBadge map={reconStatusMap} value={d.status} /> },
    {
      header: c.colActions,
      cell: (d) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setCurrent(d)}>{c.actionDetail}</Button>
          {canDecide(d) && <Button size="sm" variant="ghost" onClick={() => setResolving(d)}>{c.actionResolve}</Button>}
          <RowActions actions={[canDecide(d) && { label: c.btnIgnore, danger: true, onSelect: () => void askIgnore(d) }]} />
        </div>
      ),
    },
  ];

  return (
    <>
      {/* 四轴总览摆在最上面：先回答「哪一类在看、哪一类没看」，再看具体差异 */}
      {!repair && <ReconAxes c={c} />}
      <HelpNote className="mb-3">{repair ? c.repairNotice : c.payNotice}</HelpNote>
      {/*
        ⚠️ **这一条不能省，而且空表时更要显示。**
        后端 ReconService 的类注释写着「页面照它显示提示条，
        否则『今天没有差异』是句假话」—— 而这个接口在此之前
        没有任何调用方，所以那句假话一直挂在这一页上。

        渠道账单接上之后 channelBillConnected 变 true，这条自然消失 ——
        判据来自后端，端上不做第二套。
      */}
      {coverage.data && !coverage.data.channelBillConnected && (
        <Notice className="mb-3" tone="warning">{coverage.data.note}</Notice>
      )}
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchRecon}>
        {!repair && (
          <>
            <FilterSelect aria-label={c.filterDiffType} value={diffType} onChange={(v) => { setDiffType(v); setPage(1); }} options={diffTypeMap} allLabel={c.filterDiffTypeAll} />
            <FilterSelect aria-label={c.filterReconStatus} value={reconStatus} onChange={(v) => { setReconStatus(v); setPage(1); }} options={reconStatusMap} allLabel={c.filterReconStatusAll} />
          </>
        )}
      </Toolbar>
      <PagedTable
        query={recon}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={recon.isLoading}
        columns={columns}
        rowKey={(d) => d.diffNo}
        empty={repair ? c.emptyRepair : c.emptyRecon}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current ? fill(c.drawerRecon, { no: current.diffNo }) : ""}
        desc={current ? diffTypeMap[current.type].label : undefined}
        width="w-[560px]"
        footer={current && canDecide(current) ? (
          <>
            <Button variant="outline" onClick={() => void askIgnore(current)}>{c.btnIgnore}</Button>
            <Button onClick={() => setResolving(current)}>{c.actionResolve}</Button>
          </>
        ) : null}
      >
        {current && (
          <>
            <DrawerSection first title={c.secRecon}>
              <FieldGrid>
                <Field className="mb-3" label={c.colBillDate}>{current.billDate}</Field>
                <Field className="mb-3" label={c.colChannel}>{current.channel}</Field>
                <Field className="mb-3" label={c.colChannelAmount}>{money(current.channelAmount)}</Field>
                <Field className="mb-3" label={c.colPlatformAmount}>{money(current.platformAmount)}</Field>
                <Field className="mb-3" label={c.colChannelTxn}>{current.channelTxnNo ?? c.none}</Field>
                <Field className="mb-3" label={c.colSubOrderNo}>{current.orderNo ?? c.none}</Field>
              </FieldGrid>
            </DrawerSection>
            {current.status !== "PENDING" && (
              <DrawerSection title={c.secDecide}>
                <FieldGrid>
                  <Field className="mb-3" label={c.colReconStatus}><StatusBadge map={reconStatusMap} value={current.status} /></Field>
                  <Field className="mb-3" label={c.fieldRecovered}>{current.recoveredOrderNo ?? c.none}</Field>
                  <Field className="mb-3" label={c.fieldResolvedBy}>{current.resolvedBy ?? c.none}</Field>
                  <Field className="mb-3" label={c.fieldResolvedAt}>{fmtTime(current.resolvedAt)}</Field>
                </FieldGrid>
                <Field className="mb-0" label={c.fieldResolution}>{current.resolution ?? c.none}</Field>
              </DrawerSection>
            )}
          </>
        )}
      </Drawer>

      {resolving && (
        <ReconResolveDialog key={resolving.diffNo} c={c} diff={resolving} onClose={() => setResolving(null)}
          onDone={() => { invalidate(); setResolving(null); setCurrent(null); }} />
      )}
      {dialog}
    </>
  );
}
