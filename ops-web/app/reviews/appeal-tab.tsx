"use client";

// 评价申诉。成立与驳回各是一个确认框，两边都要写裁决说明 —— 商家会原样看到。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import { notify } from "@/lib/notify";
import type { ReviewAppeal } from "@/lib/types";
import { AppealStatusBadge } from "@/components/status";
import { Button } from "@/components/ui/button";
import { type Column } from "@/components/ui/data-table";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Drawer, Field } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { IdCell } from "@/components/ui/misc";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { ReviewsCopy } from "./copy";

export function AppealTab({ c, canAudit }: { c: ReviewsCopy; canAudit: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const { page, setPage, size, setSize } = usePaging();
  const [keyword, setKeyword] = useState("");
  const [current, setCurrent] = useState<ReviewAppeal | null>(null);

  const q = { keyword, page, size };
  const list = useQuery({ queryKey: ["review-appeals", q], queryFn: () => api.listReviewAppeals(q) });

  const invalidate = () => {
    qc.invalidateQueries({ queryKey: ["reviews"] });
    qc.invalidateQueries({ queryKey: ["review-appeals"] });
  };
  const decide = useMutation({
    mutationFn: (v: { appealNo: string; uphold: boolean; verdict: string }) => api.decideAppeal(v.appealNo, v.uphold, v.verdict),
    onSuccess: (a) => {
      invalidate(); setCurrent(null);
      notify.success(a.status === "UPHELD" ? c.toastAppealUpheld : c.toastAppealDismissed);
    },
  });
  const ask = (a: ReviewAppeal, uphold: boolean) => confirm({
    title: uphold ? c.btnUphold : c.btnKeepReview, desc: `${a.appealNo} · ${a.merchantName}`,
    danger: uphold, confirmText: uphold ? c.actionUphold : c.btnKeepReview,
    requireReason: true, reasonHint: c.verdictPlaceholder,
    action: (verdict) => decide.mutateAsync({ appealNo: a.appealNo, uphold, verdict }),
  });
  const canDecide = (a: ReviewAppeal) => a.status === "PENDING" && canAudit;

  const columns: Column<ReviewAppeal>[] = [
    { header: c.colAppealNo, cell: (a) => a.appealNo, numeric: true, align: "start" },
    { header: c.colMerchant, cell: (a) => a.merchantName },
    { header: c.colRelatedReview, cell: (a) => <IdCell value={a.reviewNo} />, numeric: true, align: "start" },
    {
      header: c.colReason,
      width: "24rem",
      className: "whitespace-normal",
      cell: (a) => <span className="line-clamp-1 text-muted-foreground">{a.reason}</span>,
    },
    { header: c.colEvidence, cell: (a) => a.evidenceCount, numeric: true },
    { header: c.colSubmittedAt, cell: (a) => fmtTime(a.submittedAt) },
    { header: c.colStatus, cell: (a) => <AppealStatusBadge value={a.status} /> },
    {
      header: c.colActions,
      // 行内只留「维持」：「成立」会下架那条评价，收进「更多」，免得没看详情就点到
      cell: (a) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setCurrent(a)}>{c.actionView}</Button>
          {canDecide(a) && <Button size="sm" variant="ghost" onClick={() => void ask(a, false)}>{c.btnKeepReview}</Button>}
          <RowActions actions={[canDecide(a) && { label: c.actionUphold, danger: true, onSelect: () => void ask(a, true) }]} />
        </div>
      ),
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchAppeal} />
      <PagedTable
        query={list} page={page} size={size} onPage={setPage} onSize={setSize}
        columns={columns} rowKey={(a) => a.appealNo} empty={c.emptyAppeals}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current ? fill(c.drawerAppeal, { name: current.merchantName }) : ""}
        desc={current?.appealNo}
        width="w-[560px]"
        footer={current && canDecide(current) ? (
          <>
            <Button variant="outline" onClick={() => void ask(current, false)}>{c.btnKeepReview}</Button>
            <Button onClick={() => void ask(current, true)}>{c.actionUphold}</Button>
          </>
        ) : null}
      >
        {current && (
          <div>
            {/* **被申诉的那条评价要先出现**：裁决人判的是它，不是申诉书。
                只给单号的话，他要切页签、改筛选、自己去列表里找 ——
                实际发生的是没人去找，于是裁决只听得到商家一方的陈述。 */}
            <Field label={c.colRelatedReview}>
              <span className="text-muted-foreground">{current.reviewNo}</span>
              <p className="mt-1 whitespace-pre-wrap">
                <span className="mr-2">{"★".repeat(current.reviewRating)}{"☆".repeat(Math.max(0, 5 - current.reviewRating))}</span>
                {current.reviewContent}
              </p>
            </Field>
            <Field label={c.fieldAppealReason}><p className="whitespace-pre-wrap">{current.reason}</p></Field>
            <Field label={c.fieldEvidence}>{current.evidenceCount ? fill(c.evidenceCount, { n: current.evidenceCount }) : c.none}</Field>
            {current.verdict && <Field label={c.fieldVerdict}>{current.verdict}</Field>}
          </div>
        )}
      </Drawer>
      {dialog}
    </>
  );
}
