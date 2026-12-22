"use client";

// 帮助中心条目。上架在行内开关，内容在弹窗里改。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import type { FaqEntry } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { DataTable, type Column } from "@/components/ui/data-table";
import { FormDialog } from "@/components/ui/form-dialog";
import { HelpNote } from "@/components/ui/help-note";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { IdCell } from "@/components/ui/misc";
import { Switch } from "@/components/ui/switch";
import { Textarea } from "@/components/ui/textarea";
import { Toolbar } from "@/components/ui/toolbar";
import type { MessageCopy } from "./copy";

export function FaqTab({ c, canEdit }: { c: MessageCopy; canEdit: boolean }) {
  const qc = useQueryClient();
  /** entry 为 null = 新增 */
  const [editing, setEditing] = useState<{ entry: FaqEntry | null } | null>(null);
  const faqs = useQuery({ queryKey: ["faqs"], queryFn: () => api.listFaqs({ size: 100 }) });
  const publish = useMutation({
    mutationFn: (v: { no: string; published: boolean }) => api.setFaqPublished(v.no, v.published),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["faqs"] }); notify.success(c.toastPublished); },
  });

  const columns: Column<FaqEntry>[] = [
    { header: c.colFaqNo, cell: (f) => <IdCell value={f.faqNo} />, numeric: true, align: "start" },
    { header: c.colQuestion, cell: (f) => f.question, className: "whitespace-normal", width: "20rem" },
    { header: c.colCategory, cell: (f) => f.category },
    {
      header: c.colAnswer,
      cell: (f) => (f.answer ? <span className="line-clamp-1 text-muted-foreground">{f.answer}</span> : <Badge tone="warning">{c.answerMissing}</Badge>),
      className: "whitespace-normal",
      width: "22rem",
    },
    { header: c.colViews, cell: (f) => f.views, numeric: true },
    {
      header: c.colPublished,
      cell: (f) => (
        <Switch checked={f.published} disabled={!canEdit} aria-label={fill(c.ariaPublish, { q: f.question })}
          onChange={(v) => publish.mutate({ no: f.faqNo, published: v })} />
      ),
    },
    {
      header: c.colActions,
      cell: (f) =>
        canEdit ? (
          <Button size="sm" variant="ghost" onClick={() => setEditing({ entry: f })}>{c.actionEdit}</Button>
        ) : <span className="text-muted-foreground">—</span>,
    },
  ];

  return (
    <>
      <HelpNote className="mb-3">{c.faqNotice}</HelpNote>
      <Toolbar onAdd={() => setEditing({ entry: null })} addLabel={c.addFaqLabel} canAdd={canEdit} />
      <DataTable
        columns={columns} rows={faqs.data?.records} loading={faqs.isLoading}
        error={faqs.error} onRetry={() => faqs.refetch()}
        rowKey={(f) => f.faqNo}
        empty={c.emptyFaq}
        emptyAction={canEdit ? <Button size="sm" onClick={() => setEditing({ entry: null })}>{c.addFaqLabel}</Button> : undefined}
      />
      {editing && <FaqDialog c={c} entry={editing.entry} onClose={() => setEditing(null)} />}
    </>
  );
}

function FaqDialog({ c, entry, onClose }: { c: MessageCopy; entry: FaqEntry | null; onClose: () => void }) {
  const qc = useQueryClient();
  const [form, setForm] = useState({ question: entry?.question ?? "", answer: entry?.answer ?? "", category: entry?.category ?? "" });
  const save = useMutation({
    mutationFn: () => api.saveFaq({ faqNo: entry?.faqNo ?? "", ...form }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["faqs"] }); notify.success(c.toastSaved); onClose(); },
  });
  return (
    <FormDialog open wide title={entry ? c.faqDrawerEdit : c.faqDrawerNew} desc={entry?.faqNo} onClose={onClose}
      submitText={c.save} submitting={save.isPending} disabled={!form.question.trim()} onSubmit={() => save.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="fq-q" required>{c.fieldQuestion}</Label>
        <Input id="fq-q" className="w-full" value={form.question}
          onChange={(e) => setForm((p) => ({ ...p, question: e.target.value }))} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="fq-cat">{c.fieldCategory}</Label>
        <Input id="fq-cat" className="w-full" placeholder={c.categoryPlaceholder} value={form.category}
          onChange={(e) => setForm((p) => ({ ...p, category: e.target.value }))} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="fq-a">{c.fieldAnswer}</Label>
        <Textarea value={form.answer} onChange={(v) => setForm((p) => ({ ...p, answer: v }))}
          placeholder={c.answerPlaceholder} />
        <p className="txt-caption text-muted-foreground">{c.answerHint}</p>
      </div>
    </FormDialog>
  );
}
