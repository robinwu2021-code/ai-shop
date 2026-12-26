"use client";

// 主题分类（陈列，批 E）—— **已接真后端** `/ops/topics/**`。
//
// 与同一页上另外三个 tab 管的是三件不同的事：
//   · 类目     = 这是什么货、要什么资质（准入门槛，改动最重）
//   · 标准品库 = 这件货长什么样（录入模板）
//   · 主题     = **这周首页摆什么**（陈列，改动最频繁、后果最轻）
//
// 不与营销活动合并：运营想做「早餐必备」时往往只是想把这 20 件摆到一起，
// 并不想降价。合并的结果是他为了摆个专题被迫建一个 0 折扣的活动。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { onSaleGoodsSource } from "@/lib/option-sources";
import { fill } from "@/lib/use-copy";
import { fmtTime } from "@/lib/utils";
import type { ProductGoods, Topic } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { HelpNote } from "@/components/ui/help-note";
import { Notice } from "@/components/ui/notice";
import { RemoteMultiSelect } from "@/components/ui/remote-select";
import { Toolbar } from "@/components/ui/toolbar";
import type { ProductsCopy } from "./copy";

type Form = {
  topicNo?: string;
  title: string;
  subtitle: string;
  sort: string;
  /** 档期用 `datetime-local` 的字符串形态；**空串 = 常设**，不是 0 */
  startAt: string;
  endAt: string;
};

const EMPTY: Form = { title: "", subtitle: "", sort: "0", startAt: "", endAt: "" };

/** `datetime-local` ↔ 毫秒。空串与 undefined 是同一件事：没有档期 */
const toMillis = (v: string) => (v ? new Date(v).getTime() : undefined);
const toInput = (v?: number) =>
  v ? new Date(v - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 16) : "";

async function allTopicGoods(topicNo: string) {
  const rows: ProductGoods[] = [];
  for (let page = 1; ; page++) {
    const p = await api.listTopicGoods(topicNo, { page, size: 100 });
    rows.push(...p.records);
    if (!p.records.length || rows.length >= p.total) return rows;
  }
}

export function TopicsTab({ c, canEdit }: { c: ProductsCopy; canEdit: boolean }) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const { confirm, dialog } = useConfirm();
  const [form, setForm] = useState<Form | null>(null);
  /** 正在挑商品的专题。与编辑抽屉分开：改名字与换货是两件事，同一个抽屉里会互相打断 */
  const [picking, setPicking] = useState<Topic | null>(null);
  /** null = 还没动过，显示专题现有的那些 */
  const [draft, setDraft] = useState<string[] | null>(null);

  const topics = useQuery({ queryKey: ["topics"], queryFn: () => api.listTopics() });
  // 保存是整组替换：原有的没读全就保存，没读到的会被当成移除。所以一页页读完，读完之前不给存
  const current = useQuery({
    queryKey: ["topic-goods", picking?.topicNo],
    queryFn: () => allTopicGoods(picking!.topicNo),
    enabled: !!picking,
    staleTime: 0, gcTime: 0,
  });

  const picked = draft ?? current.data?.map((g) => g.goodsNo) ?? [];

  const invalidate = () => qc.invalidateQueries({ queryKey: ["topics"] });

  const save = useMutation({
    mutationFn: () =>
      api.saveTopic({
        topicNo: form!.topicNo,
        title: form!.title,
        subtitle: form!.subtitle,
        sort: Number(form!.sort) || 0,
        startAt: toMillis(form!.startAt),
        endAt: toMillis(form!.endAt),
      }),
    onSuccess: () => { invalidate(); setForm(null); notify.success(c.topicSaved); },
  });

  const archive = useMutation({
    mutationFn: (v: { topicNo: string; archived: boolean }) =>
      api.setTopicArchived(v.topicNo, v.archived),
    onSuccess: () => { invalidate(); notify.success(c.topicSaved); },
  });

  const saveGoods = useMutation({
    mutationFn: () => api.setTopicGoods(picking!.topicNo, picked),
    onSuccess: () => {
      invalidate();
      qc.invalidateQueries({ queryKey: ["topic-goods"] });
      setPicking(null);
      notify.success(c.topicGoodsSaved);
    },
  });

  function openPick(t: Topic) {
    setPicking(t);
    setDraft(null);
  }

  const columns: Column<Topic>[] = [
    { header: c.topicColTitle, cell: (t) => t.title },
    { header: c.topicColSubtitle, cell: (t) => t.subtitle ?? "—" },
    { header: c.topicColSort, cell: (t) => t.sort, numeric: true },
    {
      header: c.topicColRange,
      // 常设专题（没档期）要一眼看得出来 —— 它与「配错了时间」长得完全不同
      cell: (t) =>
        t.startAt || t.endAt
          ? `${t.startAt ? fmtTime(t.startAt) : "—"} ~ ${t.endAt ? fmtTime(t.endAt) : "—"}`
          : c.topicAlways,
    },
    {
      header: c.topicColGoods,
      // 空专题在 C 端是一个点进去什么都没有的入口 —— 列表要看得见
      cell: (t) =>
        t.goodsCount > 0
          ? fill(c.topicGoodsCount, { n: t.goodsCount })
          : <span className="text-[var(--warning)]">{c.topicEmpty}</span>,
    },
    {
      header: c.topicColStatus,
      cell: (t) =>
        t.status === "ARCHIVED"
          ? <Badge tone="muted">{c.topicArchived}</Badge>
          : <Badge tone="success">{c.topicActive}</Badge>,
    },
    {
      header: c.colActions,
      cell: (t) =>
        canEdit ? (
          <div className="flex items-center gap-2">
            <Button size="sm" variant="ghost" onClick={() => setForm({
              topicNo: t.topicNo, title: t.title, subtitle: t.subtitle ?? "",
              sort: String(t.sort), startAt: toInput(t.startAt), endAt: toInput(t.endAt),
            })}>{c.topicEdit}</Button>
            <Button size="sm" variant="ghost" onClick={() => openPick(t)}>{c.topicPick}</Button>
            <RowActions actions={[
              t.status === "ARCHIVED"
                ? { label: c.topicUnarchive, onSelect: () => archive.mutate({ topicNo: t.topicNo, archived: false }) }
                : {
                  label: c.topicArchive, danger: true,
                  onSelect: () => void confirm({
                    title: fill(c.topicArchiveTitle, { name: t.title }), desc: c.topicArchiveDesc,
                    danger: true, confirmText: c.topicArchive,
                    action: () => archive.mutateAsync({ topicNo: t.topicNo, archived: true }),
                  }),
                },
            ]} />
          </div>
        ) : null,
    },
  ];

  return (
    <>
      <HelpNote className="mb-3">{c.topicNotice}</HelpNote>

      {canEdit && (
        <Toolbar>
          <Button onClick={() => setForm({ ...EMPTY })}>{c.topicNew}</Button>
        </Toolbar>
      )}

      <DataTable rows={topics.data ?? []} columns={columns} rowKey={(t) => t.topicNo} empty={c.topicListEmpty}
                 loading={topics.isLoading} error={topics.error} onRetry={() => topics.refetch()} />

      <Drawer
        open={!!form}
        onOpenChange={(o) => !o && setForm(null)}
        title={form?.topicNo ? c.topicEdit : c.topicNew}
        footer={form ? (
          <>
            <Button variant="outline" onClick={() => setForm(null)}>{c.cancel}</Button>
            <Button disabled={!form.title.trim()} loading={save.isPending} onClick={() => save.mutate()}>
              {c.topicSave}
            </Button>
          </>
        ) : null}
      >
        {form && (
          <DrawerSection first title={c.topicSectionBasic}>
            <Field label={c.topicColTitle}>
              <Input value={form.title} onChange={(e) => setForm((p) => p && { ...p, title: e.target.value })} />
            </Field>
            <Field label={c.topicColSubtitle}>
              <Input value={form.subtitle} onChange={(e) => setForm((p) => p && { ...p, subtitle: e.target.value })} />
            </Field>
            <Field label={c.topicColSort}>
              <Input value={form.sort} onChange={(e) => setForm((p) => p && { ...p, sort: e.target.value })} />
            </Field>
            {/* 档期两头都可空 —— 常设专题填一个假的结束时间会让它某天悄悄消失 */}
            <Field label={c.topicStart}>
              <Input type="datetime-local" value={form.startAt}
                onChange={(e) => setForm((p) => p && { ...p, startAt: e.target.value })} />
            </Field>
            <Field label={c.topicEnd}>
              <Input type="datetime-local" value={form.endAt}
                onChange={(e) => setForm((p) => p && { ...p, endAt: e.target.value })} />
            </Field>
            <p className="mt-1 txt-caption text-muted-foreground">{c.topicRangeHint}</p>
          </DrawerSection>
        )}
      </Drawer>

      <Drawer
        open={!!picking}
        onOpenChange={(o) => !o && setPicking(null)}
        title={picking ? fill(c.topicPickTitle, { name: picking.title }) : ""}
        footer={picking ? (
          <>
            <Button variant="outline" onClick={() => setPicking(null)}>{c.cancel}</Button>
            <Button loading={saveGoods.isPending} disabled={!current.data} onClick={() => saveGoods.mutate()}>{c.topicSaveGoods}</Button>
          </>
        ) : null}
      >
        {picking && (
          <DrawerSection first title={c.topicSectionGoods}>
            <Notice tone="info" className="mb-3">{c.topicPickNotice}</Notice>
            {current.isError ? (
              <Notice tone="warning">
                {c.topicLoadFailed}
                <Button className="ms-2" size="sm" variant="outline" onClick={() => void current.refetch()}>{t("table.retry")}</Button>
              </Notice>
            ) : (
              <>
                <Label>{current.data ? fill(c.topicPicked, { n: picked.length }) : t("picker.loading")}</Label>
                {/* 候选只列在售的 —— 摆一件下架货进去，C 端点进去是空位 */}
                <RemoteMultiSelect className="mt-2" source={onSaleGoodsSource} aria-label={c.topicSectionGoods}
                  disabled={!current.data} emptyText={c.topicPoolEmpty} values={picked} onChange={setDraft}
                  knownNames={Object.fromEntries((current.data ?? []).map((g) => [g.goodsNo, `${g.title.zh} · ${g.merchantName}`]))} />
              </>
            )}
          </DrawerSection>
        )}
      </Drawer>

      {dialog}
    </>
  );
}
