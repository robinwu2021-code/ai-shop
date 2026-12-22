"use client";

// 评价审核。详情抽屉只读；通过与下架各是一个确认框（下架要写原因，通过不用）。
//
// 刷评识别（P-13.1.5）**不单独成页**：它是评价行上的风险标 + 一个筛选开关。
// 单独一页会变成"看得见但没法处置"的孤岛 —— 发现刷评后要做的动作（下架）就在审核队列里。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import { notify } from "@/lib/notify";
import type { Review } from "@/lib/types";
import { ReviewStatusBadge, RiskFlagBadges, useReviewStatusMap } from "@/components/status";
import { Button } from "@/components/ui/button";
import { type Column } from "@/components/ui/data-table";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Drawer, Field, FieldGrid } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { Notice } from "@/components/ui/notice";
import { IdCell } from "@/components/ui/misc";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { ReviewsCopy } from "./copy";

/** 星级用字符而不是图标：列表里 5 个图标会把行撑高，且扫描时不如字符整齐。 */
const stars = (n: number) => "★".repeat(n) + "☆".repeat(5 - n);

export function ReviewTab({ c, canAudit }: { c: ReviewsCopy; canAudit: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const statusMap = useReviewStatusMap();
  const { page, setPage, size, setSize } = usePaging();
  const [keyword, setKeyword] = useState("");
  /*
   * **默认看全部，不是「待审核」**。
   *
   * 这一版是**先发后审**：后端 `ReviewServiceImpl.create()` 直接落 `PASSED`，
   * 从来不产生 `PENDING`（P-13.1.1 的敏感词/风控入队还没做）。
   * 默认筛 PENDING 的结果是：运营每次打开这一页都看到「待审队列已清空」，
   * 而库里躺着几十条评价 —— 他会以为审核功能在正常空转，直到有人投诉才发现
   * 从没审过任何一条。
   *
   * 敏感词入队做出来之后，把这里改回 PENDING，并同步改 emptyAudit 的文案。
   */
  const [status, setStatus] = useState("");
  const [risky, setRisky] = useState("");
  const [current, setCurrent] = useState<Review | null>(null);

  const q = { keyword, status, risky, page, size };
  const list = useQuery({ queryKey: ["reviews", q], queryFn: () => api.listReviews(q) });

  const invalidate = () => {
    qc.invalidateQueries({ queryKey: ["reviews"] });
    qc.invalidateQueries({ queryKey: ["review-appeals"] });
  };
  const decide = useMutation({
    mutationFn: (v: { reviewNo: string; pass: boolean; reason?: string }) => api.decideReview(v.reviewNo, v.pass, v.reason),
    onSuccess: (r) => {
      invalidate(); setCurrent(null);
      notify.success(r.status === "PASSED" ? c.toastPassed : c.toastTakenDown);
    },
  });
  const askPass = (r: Review) => confirm({
    title: fill(c.passTitle, { no: r.reviewNo }), desc: r.merchantName, confirmText: c.btnPass,
    action: () => decide.mutateAsync({ reviewNo: r.reviewNo, pass: true }),
  });
  const askTakeDown = (r: Review) => confirm({
    title: fill(c.takeDownTitle, { no: r.reviewNo }), desc: r.merchantName, confirmText: c.btnTakeDown, danger: true,
    requireReason: true, reasonHint: c.takeDownPlaceholder,
    action: (reason) => decide.mutateAsync({ reviewNo: r.reviewNo, pass: false, reason }),
  });
  const canDecide = (r: Review) => r.status === "PENDING" && canAudit;

  const columns: Column<Review>[] = [
    { header: c.colReviewNo, cell: (r) => <IdCell value={r.reviewNo} />, numeric: true, align: "start" },
    { header: c.colMerchant, cell: (r) => r.merchantName },
    { header: c.colScore, cell: (r) => <span title={fill(c.scoreTitle, { n: r.score })}>{stars(r.score)}</span> },
    {
      header: c.colContent,
      width: "24rem",
      // 长文案换行会把行撑高，列表里给一行 + 抽屉看全文
      className: "whitespace-normal",
      cell: (r) => <span className="line-clamp-1">{r.content}</span>,
    },
    { header: c.colImages, cell: (r) => r.imageCount, numeric: true },
    { header: c.colRiskFlags, cell: (r) => <RiskFlagBadges flags={r.riskFlags} /> },
    { header: c.colTime, cell: (r) => fmtTime(r.createdAt) },
    { header: c.colStatus, cell: (r) => <ReviewStatusBadge value={r.status} /> },
    {
      header: c.colActions,
      cell: (r) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setCurrent(r)}>{c.actionView}</Button>
          {canDecide(r) && <Button size="sm" variant="ghost" onClick={() => void askPass(r)}>{c.btnPass}</Button>}
          <RowActions actions={[canDecide(r) && { label: c.btnTakeDown, danger: true, onSelect: () => void askTakeDown(r) }]} />
        </div>
      ),
    },
  ];

  return (
    <>
      <Notice className="mb-3">{c.notice}</Notice>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchAudit}>
        <FilterSelect aria-label={c.filterStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }} options={statusMap} allLabel={c.filterStatusAll} />
        <FilterSelect aria-label={c.filterRisky} value={risky} onChange={(v) => { setRisky(v); setPage(1); }}
          options={[{ value: "1", label: c.riskyOnly }]} allLabel={c.filterRiskyAll} />
      </Toolbar>
      <PagedTable
        query={list} page={page} size={size} onPage={setPage} onSize={setSize}
        columns={columns} rowKey={(r) => r.reviewNo} empty={c.emptyAudit}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current ? `${current.merchantName} · ${fill(c.drawerScore, { n: current.score })}` : ""}
        desc={current?.reviewNo}
        width="w-[560px]"
        footer={current && canDecide(current) ? (
          <>
            <Button variant="destructive" onClick={() => void askTakeDown(current)}>{c.btnTakeDown}</Button>
            <Button onClick={() => void askPass(current)}>{c.btnPass}</Button>
          </>
        ) : null}
      >
        {current && (
          <div>
            <FieldGrid>
              <Field className="mb-3" label={c.fieldScoreProduct}>{current.scoreProduct}</Field>
              <Field className="mb-3" label={c.fieldScoreFulfill}>{current.scoreFulfill}</Field>
              <Field className="mb-3" label={c.fieldScoreService}>{current.scoreService}</Field>
              <Field className="mb-3" label={c.fieldOrder}>{current.orderNo}</Field>
            </FieldGrid>
            <Field label={c.fieldContent}><p className="whitespace-pre-wrap">{current.content}</p></Field>
            <Field label={c.fieldImages}>{current.imageCount ? fill(c.imagesCount, { n: current.imageCount }) : c.none}</Field>
            <Field label={c.colRiskFlags}><RiskFlagBadges flags={current.riskFlags} /></Field>
            {current.reason && <Field label={c.fieldTakeDownReason}>{current.reason}</Field>}
          </div>
        )}
      </Drawer>
      {dialog}
    </>
  );
}
