"use client";

// 平台禁售词（商品①）。商家提审商品时前置校验标题。
//
// **此前只有事后驳回**：带违禁词的标题会进审核队列、占一个审核员的时间、再被驳回，
// 而商家隔几天才知道要改哪个字。2026-09-03 线上 194 件卡在审核里，
// 而这条链的入口没有任何前置检查。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { useCan } from "@/lib/use-can";
import type { BannedWord, ProductPolicy } from "@/lib/types";
import { DataTable, type Column } from "@/components/ui/data-table";
import { HelpNote } from "@/components/ui/help-note";
import { Toolbar } from "@/components/ui/toolbar";
import { Drawer } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { CheckboxField } from "@/components/ui/checkbox";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import type { ProductsCopy } from "./copy";

export function BannedWordTab({ c }: { c: ProductsCopy }) {
  const allow = useCan();
  // 读与写分开：加一个词会让存量商品下次提审全被拦，与「看一眼词表」不是一件事
  const canEdit = allow("product:category:update");
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const [adding, setAdding] = useState(false);
  const [policyOpen, setPolicyOpen] = useState(false);

  const list = useQuery({ queryKey: ["banned-words"], queryFn: () => api.bannedWords() });
  const policy = useQuery({ queryKey: ["product-policy"], queryFn: () => api.productPolicy() });
  const remove = useMutation({
    mutationFn: (id: number) => api.removeBannedWord(id),
    onSuccess: (rows) => qc.setQueryData(["banned-words"], rows),
  });

  const columns: Column<BannedWord>[] = [
    { header: c.bwWord, cell: (w) => <span className="font-mono">{w.word}</span> },
    // 理由原样进商家收到的报错，所以它在表里也要显眼 —— 空着的那些该补
    { header: c.bwReason,
      cell: (w) => w.reason || <span className="text-[var(--destructive-ink)]">{c.bwNoReason}</span> },
    {
      header: c.bwAction,
      cell: (w) => (canEdit ? (
        <RowActions actions={[{
          label: c.bwRemove, danger: true, disabled: remove.isPending,
          onSelect: () => void confirm({
            title: c.bwRemoveTitle.replace("{w}", w.word),
            desc: c.bwRemoveDesc,
            danger: true, confirmText: c.bwRemove,
            action: () => remove.mutateAsync(w.id),
          }),
        }]} />
      ) : <span className="text-muted-foreground">—</span>),
    },
  ];

  return (
    <>
      {dialog}
      <HelpNote title={c.bwHelpTitle}>{c.bwHelp}</HelpNote>

      {!canEdit && <ReadOnlyNotice what={c.bwReadOnly} perm="product:category:update" className="mb-3" />}

      <Toolbar onAdd={() => setAdding(true)} addLabel={c.bwNew} canAdd={canEdit}>
        {policy.data && (
          <Button size="sm" variant="secondary" className="ms-auto" onClick={() => setPolicyOpen(true)}>{c.bpTitle}</Button>
        )}
      </Toolbar>

      <DataTable rows={list.data} columns={columns} loading={list.isPending}
        error={list.error} onRetry={() => void list.refetch()}
        rowKey={(w) => String(w.id)} empty={c.bwEmpty} />

      {adding && <AddWordDialog c={c} onClose={() => setAdding(false)} />}
      {policyOpen && policy.data && (
        <PolicyDrawer c={c} policy={policy.data} canEdit={canEdit} onClose={() => setPolicyOpen(false)} />
      )}
    </>
  );
}

/** 新增一个禁售词 */
function AddWordDialog({ c, onClose }: { c: ProductsCopy; onClose: () => void }) {
  const qc = useQueryClient();
  const [word, setWord] = useState("");
  const [reason, setReason] = useState("");
  const add = useMutation({
    mutationFn: () => api.addBannedWord({ word: word.trim(), reason: reason.trim() || undefined }),
    onSuccess: (rows) => {
      qc.setQueryData(["banned-words"], rows);
      notify.success(c.bwAdded);
      onClose();
    },
  });
  return (
    <FormDialog open title={c.bwNew} onClose={onClose} submitText={c.bwAdd}
      disabled={!word.trim()} submitting={add.isPending} onSubmit={() => add.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="bw-word" required>{c.bwWord}</Label>
        <Input id="bw-word" className="w-full" value={word} placeholder={c.bwWordPh}
          onChange={(e) => setWord(e.target.value)} />
      </div>
      {/* 理由不是可选的装饰：它会原样出现在商家看到的报错里 */}
      <div className="space-y-1">
        <Label htmlFor="bw-reason">{c.bwReason}</Label>
        <Input id="bw-reason" className="w-full" value={reason} placeholder={c.bwReasonPh}
          onChange={(e) => setReason(e.target.value)} />
      </div>
    </FormDialog>
  );
}

/**
 * 三条约束（商品①）。**默认全关，等于今天的行为** ——
 * 一旦打开，命中的存量商品下次提审全会被拦，而平台上正有 194 件在审。
 * 所以抽屉第一行就写着「开之前先看看会拦下多少」，而不是让人先开了再说。
 *
 * 填完点保存才生效：边改边存的话，把「60」改成「8」的中间态是「6」，
 * 那一瞬间的规则会真的拦下提交，谁也查不出原因。
 */
function PolicyDrawer({ c, policy, canEdit, onClose }: {
  c: ProductsCopy; policy: ProductPolicy; canEdit: boolean; onClose: () => void;
}) {
  const qc = useQueryClient();
  const [form, setForm] = useState({
    requireCover: policy.requireCover,
    titleMin: String(policy.titleMinLength),
    titleMax: String(policy.titleMaxLength),
  });
  const len = (v: string) => Math.max(0, Math.floor(Number(v) || 0));
  const save = useMutation({
    mutationFn: () => api.saveProductPolicy({
      ...policy, requireCover: form.requireCover, titleMinLength: len(form.titleMin), titleMaxLength: len(form.titleMax),
    }),
    onSuccess: (v) => {
      qc.setQueryData(["product-policy"], v);
      notify.success(c.bpSaved);
      onClose();
    },
  });
  return (
    <Drawer open onOpenChange={(o) => !o && onClose()} title={c.bpTitle}
      footer={canEdit ? (
        <>
          <Button variant="outline" onClick={onClose}>{c.cancel}</Button>
          <Button loading={save.isPending} onClick={() => save.mutate()}>{c.save}</Button>
        </>
      ) : null}>
      <div className="space-y-4">
        <Notice tone="warning">{c.bpWarn}</Notice>
        <CheckboxField label={c.bpRequireCover} checked={form.requireCover} disabled={!canEdit}
          onChange={(v) => setForm((p) => ({ ...p, requireCover: v === true }))} />
        <div className="space-y-1">
          <Label htmlFor="bp-min">{c.bpTitleMin}</Label>
          <Input id="bp-min" type="number" min={0} className="w-full" disabled={!canEdit} value={form.titleMin}
            onChange={(e) => setForm((p) => ({ ...p, titleMin: e.target.value }))} />
        </div>
        <div className="space-y-1">
          <Label htmlFor="bp-max">{c.bpTitleMax}</Label>
          <Input id="bp-max" type="number" min={0} className="w-full" disabled={!canEdit} value={form.titleMax}
            onChange={(e) => setForm((p) => ({ ...p, titleMax: e.target.value }))} />
        </div>
        <p className="txt-caption text-muted-foreground">{c.bpZeroMeansOff}</p>
      </div>
    </Drawer>
  );
}
