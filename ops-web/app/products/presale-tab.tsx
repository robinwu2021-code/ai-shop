"use client";

// 预售额度（矩阵 P-3.3）：预售商品列表 + 改一条预售配置。超卖只报警，处置要人判断。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { usePaging } from "@/lib/use-paging";
import { fmtTime, toDatetimeLocal } from "@/lib/utils";
import type { Sku } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { type Column } from "@/components/ui/data-table";
import { FormDialog } from "@/components/ui/form-dialog";
import { HelpNote } from "@/components/ui/help-note";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { StatRow, StatCard, IdCell } from "@/components/ui/misc";
import { PagedTable } from "@/components/ui/paged-table";
import type { ProductsCopy } from "./copy";

export function PresaleTab({ c, canEdit }: { c: ProductsCopy; canEdit: boolean }) {
  const { page, setPage, size, setSize } = usePaging();
  const [editing, setEditing] = useState<Sku | null>(null);

  const oversell = useQuery({ queryKey: ["oversell"], queryFn: () => api.listOversellSkus() });
  /*
   * 预售清单**由后端筛**（`presaleOnly`），不再拉一页回来自己 filter。
   *
   * 此前是 `listSkus({ size: 100 })` 再在下面 `filter(presaleQuota > 0)` ——
   * mock 上永远对（样本只有八条），接上真库之后预售 SKU 大概率不在前 100 条里，
   * 这个 tab 会长期显示为空，而接口 200、数据也是真的。
   */
  const presaleList = useQuery({
    queryKey: ["skus", "presale", page, size],
    queryFn: () => api.listSkus({ presaleOnly: true, page, size }),
  });

  // 后端已按 presaleOnly 筛过，这里不再二次过滤 —— 再筛一次会让分页总数与行数对不上
  const stockRows = presaleList.data?.records ?? [];
  const over = oversell.data ?? [];
  const stockColumns: Column<Sku>[] = [
    { header: c.colSkuNo, cell: (s) => <IdCell value={s.skuNo} />, numeric: true, align: "start" },
    { header: c.colTitle, cell: (s) => s.title.zh, className: "whitespace-normal", width: "16rem" },
    { header: c.colMerchant, cell: (s) => s.merchantName },
    { header: c.colPresaleQuota, cell: (s) => s.presaleQuota, numeric: true },
    {
      header: c.colSold,
      numeric: true,
      cell: (s) => (s.soldCount > s.presaleQuota ? <Badge tone="danger">{s.soldCount}</Badge> : s.soldCount),
    },
    { header: c.colCutoffAt, cell: (s) => fmtTime(s.cutoffAt) },
    { header: c.colArriveAt, cell: (s) => fmtTime(s.arriveAt) },
    {
      header: c.colActions,
      cell: (s) =>
        canEdit
          ? <Button size="sm" variant="ghost" onClick={() => setEditing(s)}>{c.actionEditPresale}</Button>
          : <span className="text-muted-foreground">-</span>,
    },
  ];

  return (
    <>
      <StatRow>
        <StatCard label={c.kpiPresale} value={stockRows.length} />
        <StatCard
          label={c.kpiOversell}
          value={over.length}
          sub={over.length > 0 ? c.kpiOversellSub : c.kpiOversellNone}
          tone={over.length > 0 ? "down" : undefined}
        />
        <StatCard label={c.kpiOversellQty} value={over.reduce((n, s) => n + (s.soldCount - s.presaleQuota), 0)} />
      </StatRow>
      <HelpNote className="mb-3">{c.stockNotice}</HelpNote>
      <PagedTable
        query={presaleList}
        page={page} size={size} onPage={setPage} onSize={setSize}
        loading={presaleList.isLoading}
        columns={stockColumns}
        rowKey={(s) => s.skuNo}
        empty={c.emptyStock}
      />

      {editing && <PresaleDialog c={c} sku={editing} onClose={() => setEditing(null)} />}
    </>
  );
}

const local = (at?: string) => (at ? toDatetimeLocal(Date.parse(at)) : "");
const iso = (v: string) => (v ? new Date(v).toISOString() : undefined);

function PresaleDialog({ c, sku, onClose }: { c: ProductsCopy; sku: Sku; onClose: () => void }) {
  const qc = useQueryClient();
  const [form, setForm] = useState({
    quota: String(sku.presaleQuota), cutoffAt: local(sku.cutoffAt), arriveAt: local(sku.arriveAt),
  });
  const quota = /^\d+$/.test(form.quota.trim()) ? Number(form.quota) : null;
  // 额度填 0 是明确关掉预售，那时不需要截单时间；清空则什么都不是，不让存
  const ready = quota === 0 || (quota !== null && !!form.cutoffAt);
  const save = useMutation({
    // arriveAt 传空 = 不改（后端语义）——「不改」与「清空」必须分开：
    // 只改额度的那次提交若把它抹掉，「截单必须早于到货」这条校验从此形同虚设
    mutationFn: () => api.setSkuPresale(sku.skuNo, Number(form.quota), iso(form.cutoffAt) ?? "", iso(form.arriveAt)),
    onSuccess: () => {
      for (const key of ["skus", "goods-pool", "oversell", "categories"]) qc.invalidateQueries({ queryKey: [key] });
      notify.success(c.toastPresaleSaved);
      onClose();
    },
  });
  return (
    <FormDialog open title={c.presaleTitle} desc={`${sku.title.zh} · ${sku.skuNo}`} onClose={onClose}
      submitText={c.save} submitting={save.isPending} disabled={!ready} onSubmit={() => save.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="ps-quota" required>{c.fieldQuota}</Label>
        <Input id="ps-quota" inputMode="numeric" className="w-full" value={form.quota}
          onChange={(e) => setForm((p) => ({ ...p, quota: e.target.value }))} />
        <p className="txt-caption text-muted-foreground">{c.quotaHint}</p>
      </div>
      <div className="space-y-1">
        <Label htmlFor="ps-cutoff" required={quota !== 0}>{c.fieldCutoff}</Label>
        <Input id="ps-cutoff" type="datetime-local" className="w-full" value={form.cutoffAt}
          onChange={(e) => setForm((p) => ({ ...p, cutoffAt: e.target.value }))} />
        <p className="txt-caption text-muted-foreground">{c.cutoffHint}</p>
      </div>
      {/* 到货时间此前只在列表里显示、没有任何地方能填 —— 那一列因此永远是空的，
          而「截单必须早于到货」这条校验也就永远校验不到东西 */}
      <div className="space-y-1">
        <Label htmlFor="ps-arrive">{c.fieldArrive}</Label>
        <Input id="ps-arrive" type="datetime-local" className="w-full" value={form.arriveAt}
          onChange={(e) => setForm((p) => ({ ...p, arriveAt: e.target.value }))} />
        <p className="txt-caption text-muted-foreground">{c.arriveHint}</p>
      </div>
    </FormDialog>
  );
}
