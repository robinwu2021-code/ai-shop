"use client";

// 商品审核（P-3.2）—— **已接真后端** `/ops/goods/**`。
//
// 粒度是 **goods 不是 sku**：审的是「这件商品能不能卖」，
// 标题、图、类目、资质都挂在 goods 上；sku 只是规格与价格。
// 拿 sku 粒度去审，同一件商品会被审好几遍，而审核人力是这条链上最贵的资源。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { usePaging } from "@/lib/use-paging";
import type { GoodsAudit } from "@/lib/types";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { FormDialog } from "@/components/ui/form-dialog";
import { ErrorState, Pagination, Skeleton } from "@/components/ui/misc";
import { HelpNote } from "@/components/ui/help-note";
import { Notice } from "@/components/ui/notice";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import type { ProductsCopy } from "./copy";

export function GoodsAuditTab({ c, canAudit }: { c: ProductsCopy; canAudit: boolean }) {
  const qc = useQueryClient();
  const { page, setPage, size, setSize } = usePaging();
  const [current, setCurrent] = useState<GoodsAudit | null>(null);
  /** 正在填「通过」弹窗；驳回只有一句理由，走确认框 */
  const [approving, setApproving] = useState(false);
  const { confirm, dialog } = useConfirm();

  const q = { page, size };
  const list = useQuery({
    queryKey: ["goods-audit", q],
    queryFn: () => api.listGoodsAuditQueue(q),
  });

  const done = (toast: string) => {
    qc.invalidateQueries({ queryKey: ["goods-audit"] });
    setApproving(false);
    setCurrent(null);
    notify.success(toast);
  };
  const reject = (g: GoodsAudit) => void confirm({
    title: c.gaRejectTitle, desc: `${g.title} · ${g.goodsNo}`,
    danger: true, requireReason: true, reasonHint: c.gaReasonPh,
    confirmText: c.gaRejectConfirm,
    action: async (reason) => {
      await api.auditGoods(g.goodsNo, false, reason);
      done(c.gaRejected);
    },
  });

  /*
   * 待审草稿的字段级差异（双版本）。**没有这一段，审核员批准的是自己没看过的版本**：
   * 审核开着时线上照卖旧版，详情抽屉里那份也是旧版 —— 真正要生效的是这份 diff。
   * null = 老链路（新建提审等），审的是内容本身，这一段整个不渲染。
   */
  const draftPreview = useQuery({
    queryKey: ["goods-draft-preview", current?.goodsNo],
    queryFn: () => api.goodsDraftPreview(current!.goodsNo),
    enabled: !!current,
  });
  /** 差异读到了才许通过；读到 null 也算读到（没有草稿）。驳回不受影响 */
  const draftSeen = draftPreview.isSuccess && !draftPreview.isFetching;

  const columns: Column<GoodsAudit>[] = [
    { header: c.gaColNo, cell: (g) => g.goodsNo, numeric: true, align: "start" },
    { header: c.gaColTitle, cell: (g) => g.title },
    { header: c.gaColType, cell: (g) => g.type },
    {
      // 类目当前恒为空（商品编辑页还没有选类目这一步）—— 标出来，
      // 免得审核的人以为是这件商品漏填了
      header: c.gaColCategory,
      cell: (g) => g.categoryNo ?? <span className="text-[var(--muted)]">{c.gaCategoryEmpty}</span>,
    },
    { header: c.gaColMerchant, cell: (g) => g.merchant?.name ?? "—" },
    {
      header: c.gaColActions,
      cell: (g) => (
        // 行内只给「审核」不给快捷通过：没看过草稿差异就批，批的是自己没看过的版本
        <Button size="sm" variant="ghost" onClick={() => setCurrent(g)}>
          {canAudit ? c.gaAction : c.actionView}
        </Button>
      ),
    },
  ];

  return (
    <>
      {!canAudit && (
        <Notice tone="warning" className="mb-3">{c.gaReadOnly}</Notice>
      )}

      <DataTable
        columns={columns}
        rows={list.data?.records ?? []}
        loading={list.isPending}
        error={list.error}
        onRetry={() => list.refetch()}
        rowKey={(g) => g.goodsNo}
        empty={c.gaEmpty}
      />
      <Pagination
        page={page}
        size={size}
        total={list.data?.total ?? 0}
        onPage={setPage}
        onSize={(v) => { setSize(v); setPage(1); }}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current?.title ?? ""}
        footer={current && canAudit ? (
          <>
            <Button variant="outline" onClick={() => reject(current)}>{c.gaReject}</Button>
            <Button disabled={!draftSeen} onClick={() => setApproving(true)}>{c.gaApprove}</Button>
          </>
        ) : null}
      >
        {current && (
          <>
            <DrawerSection first title={c.gaSectionInfo}>
              <FieldGrid>
                <Field label={c.gaColNo}>{current.goodsNo}</Field>
                <Field label={c.gaColType}>{current.type}</Field>
                <Field label={c.gaColCategory}>{current.categoryNo ?? c.gaCategoryEmpty}</Field>
                <Field label={c.gaColMerchant}>{current.merchant?.name ?? "—"}</Field>
              </FieldGrid>
              {current.subtitle && (
                <p className="mt-2 txt-body text-[var(--muted)]">{current.subtitle}</p>
              )}
              {current.status === "REJECTED" && (
                <Notice tone="danger" className="mt-3">{c.gaRejectedTag}</Notice>
              )}
            </DrawerSection>

            {draftPreview.isError
              ? <ErrorState error={draftPreview.error} onRetry={() => void draftPreview.refetch()} />
              : draftPreview.isPending && <Skeleton className="mt-4 h-20 w-full" />}
            {draftPreview.data && (
              <DrawerSection title={c.gaDraftSection}>
                <HelpNote className="mb-3">{c.gaDraftHint}</HelpNote>
                {draftPreview.data.blocked.length > 0 && (
                  <Notice tone="warning" className="mb-3">
                    {c.gaDraftBlocked}
                    {draftPreview.data.blocked.join("、")}
                  </Notice>
                )}
                <div className="space-y-2">
                  {draftPreview.data.changes.map((r) => (
                    <div key={r.field} className="txt-body">
                      <span className="text-[var(--muted)]">{r.label}：</span>
                      <span className="line-through text-[var(--muted)]">{r.before ?? "—"}</span>
                      <span className="mx-1 text-[var(--muted)]">→</span>
                      <span>{r.after ?? "—"}</span>
                    </div>
                  ))}
                  {draftPreview.data.changes.length === 0 && (
                    <p className="txt-body text-[var(--muted)]">{c.gaDraftNoChange}</p>
                  )}
                </div>
              </DrawerSection>
            )}

          </>
        )}
      </Drawer>

      {current && approving && (
        <ApproveDialog c={c} goods={current} onClose={() => setApproving(false)} onDone={() => done(c.gaApproved)} />
      )}
      {dialog}
    </>
  );
}

/** 通过：意见可空，写了会一并留档 */
function ApproveDialog({ c, goods, onClose, onDone }: {
  c: ProductsCopy; goods: GoodsAudit; onClose: () => void; onDone: () => void;
}) {
  const [note, setNote] = useState("");
  const approve = useMutation({
    mutationFn: () => api.auditGoods(goods.goodsNo, true, note),
    onSuccess: onDone,
  });
  return (
    <FormDialog open title={c.gaApproveTitle} desc={`${goods.title} · ${goods.goodsNo}`} onClose={onClose}
      submitText={c.gaApproveConfirm} submitting={approve.isPending} onSubmit={() => approve.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="ga-note">{c.gaNoteLabel}</Label>
        <Textarea id="ga-note" value={note} onChange={setNote} />
      </div>
    </FormDialog>
  );
}
