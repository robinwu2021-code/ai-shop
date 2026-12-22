"use client";

// 商品问答：详情抽屉只读；回答是 AnswerDialog，隐藏是要写原因的确认框。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import type { Question, QuestionStatus } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { type Column } from "@/components/ui/data-table";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Drawer, DrawerSection, Field } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { HelpNote } from "@/components/ui/help-note";
import { PagedTable } from "@/components/ui/paged-table";
import { SectionHeader } from "@/components/ui/section-header";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { AnswerDialog } from "./answer-dialog";
import type { ContentsCopy } from "./copy";

const useQStatusMap = (c: ContentsCopy): StatusMap<QuestionStatus> => ({
  PENDING: { label: c.qsPending, tone: "warning" },
  ANSWERED: { label: c.qsAnswered, tone: "success" },
  OFFLINE: { label: c.qsHidden, tone: "muted" },
});

export function QuestionSection({ c, canEdit }: { c: ContentsCopy; canEdit: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const statusMap = useQStatusMap(c);
  const [keyword, setKeyword] = useState("");
  const [status, setStatus] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [current, setCurrent] = useState<Question | null>(null);
  const [answering, setAnswering] = useState<Question | null>(null);

  const query = { keyword, status, page, size };
  const list = useQuery({ queryKey: ["questions", query], queryFn: () => api.listQuestions(query) });
  const done = () => { qc.invalidateQueries({ queryKey: ["questions"] }); setAnswering(null); setCurrent(null); };
  const hide = useMutation({
    mutationFn: (v: { questionNo: string; reason: string }) => api.hideQuestion(v),
    onSuccess: () => { done(); notify.success(c.toastHidden); },
  });
  const askHide = (q: Question) => confirm({
    title: fill(c.hideTitle, { no: q.questionNo }), desc: q.content, danger: true, confirmText: c.btnHide,
    requireReason: true, reasonHint: c.hideReasonPlaceholder,
    action: (reason) => hide.mutateAsync({ questionNo: q.questionNo, reason }),
  });
  const canHandle = (q: Question) => canEdit && q.status === "PENDING";

  const columns: Column<Question>[] = [
    { header: c.colQuestionNo, cell: (q) => q.questionNo, numeric: true, align: "start" },
    { header: c.colSku, cell: (q) => q.skuTitle },
    { header: c.colQuestion, cell: (q) => q.content },
    { header: c.colAnswer, cell: (q) => q.answer ?? <span className="text-muted-foreground">{c.none}</span> },
    { header: c.colQStatus, cell: (q) => <StatusBadge map={statusMap} value={q.status} /> },
    { header: c.colCreatedAt, cell: (q) => fmtTime(q.createdAt) },
    {
      header: c.colActions,
      cell: (q) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setCurrent(q)}>{c.actionView}</Button>
          {canHandle(q) && <Button size="sm" variant="ghost" onClick={() => setAnswering(q)}>{c.actionAnswer}</Button>}
          <RowActions actions={[canHandle(q) && { label: c.btnHide, danger: true, onSelect: () => void askHide(q) }]} />
        </div>
      ),
    },
  ];

  return (
    <>
      <SectionHeader className="mt-8" title={c.secQuestions} />
      <HelpNote className="mb-3">{c.qaNotice}</HelpNote>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchQuestion}>
        <FilterSelect aria-label={c.filterQStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }}
          options={statusMap} allLabel={c.filterQStatusAll} />
      </Toolbar>
      <PagedTable
        query={list} page={page} size={size} onPage={setPage} onSize={setSize}
        columns={columns} rowKey={(q) => q.questionNo} empty={c.emptyQuestion}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current ? fill(c.answerTitle, { no: current.questionNo }) : ""}
        desc={current ? statusMap[current.status].label : undefined}
        width="w-[560px]"
        footer={current && canHandle(current) ? (
          <>
            <Button variant="destructive" onClick={() => void askHide(current)}>{c.btnHide}</Button>
            <Button onClick={() => setAnswering(current)}>{c.actionAnswer}</Button>
          </>
        ) : null}
      >
        {current && (
          <div>
            <DrawerSection first title={c.secQuestion}>
              <Field className="mb-3" label={c.colSku}>{current.skuTitle}</Field>
              <Field className="mb-0" label={c.colQuestion}>{current.content}</Field>
            </DrawerSection>
            {current.status !== "PENDING" && (
              <DrawerSection title={c.secAnswer}>
                <p className="txt-body">{current.answer ?? current.hideReason ?? c.none}</p>
                <p className="mt-1 txt-caption text-muted-foreground">
                  {current.answeredAt ? `${fmtTime(current.answeredAt)} · ${current.answeredBy}` : ""}
                </p>
              </DrawerSection>
            )}
          </div>
        )}
      </Drawer>

      {answering && <AnswerDialog c={c} question={answering} onClose={() => setAnswering(null)} onDone={done} />}
      {dialog}
    </>
  );
}
