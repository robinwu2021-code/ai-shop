"use client";

// 券模板（矩阵 P-7.1）。列表只负责找到那张券；
// 编辑、发券、改预算、启停、归档各走各的载体，见 coupon-form-drawer / coupon-dialogs。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { usePaging } from "@/lib/use-paging";
import { fmtTime, money } from "@/lib/utils";
import type { Coupon, CouponStatus } from "@/lib/types";
import { CouponStatusBadge, useCouponStatusMap, useCouponTypeMap } from "@/components/status";
import { ARCHIVE_LABEL_KEY, ShowArchivedToggle, UNARCHIVE_LABEL_KEY, archiveConfirm, archivedRowClass, unarchiveConfirm } from "@/components/archive";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { PagedTable } from "@/components/ui/paged-table";
import { Progress } from "@/components/ui/progress";
import { StatusBadge } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import type { MarketingCopy } from "./copy";
import { CouponBudgetDialog, IssueCouponDialog } from "./coupon-dialogs";
import { CouponFormDrawer } from "./coupon-form-drawer";
import { couponValue } from "./coupon-format";

type Action = { kind: "create" } | { kind: "edit" | "issue" | "budget"; coupon: Coupon };

/** `canEdit` 管建 / 改 / 预算 / 启停 / 归档；`canIssue` 只管发券 —— 后端就是两个权限码 */
export function CouponsTab({ c, canEdit, canIssue }: { c: MarketingCopy; canEdit: boolean; canIssue: boolean }) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const { confirm, dialog } = useConfirm();
  const typeMap = useCouponTypeMap();
  const statusMap = useCouponStatusMap();
  const [keyword, setKeyword] = useState("");
  const [type, setType] = useState("");
  const [status, setStatus] = useState("");
  const [showArchived, setShowArchived] = useState(false);
  const { page, setPage, size, setSize } = usePaging();
  const [action, setAction] = useState<Action | null>(null);
  const close = () => setAction(null);

  const q = { keyword, type, status, showArchived, page, size };
  const list = useQuery({ queryKey: ["coupons", q], queryFn: () => api.listCoupons(q) });
  const invalidate = () => qc.invalidateQueries({ queryKey: ["coupons"] });

  const statusMut = useMutation({
    // 理由必填：后端把它写进审计，空理由 10400。此前这里不传 reason，
    // 于是**运营在真后端下点「暂停」必然失败** —— mock 没有这条校验所以演示一切正常
    mutationFn: (v: { couponNo: string; status: CouponStatus; reason: string }) =>
      api.setCouponStatus(v.couponNo, v.status, v.reason),
    onSuccess: () => { invalidate(); notify.success(c.toastCouponStatus); },
  });
  const archiveMut = useMutation<unknown, Error, { no: string; restore: boolean }>({
    mutationFn: (v) => (v.restore ? api.unarchiveCoupon(v.no) : api.archiveCoupon(v.no)),
    onSuccess: invalidate,
  });

  /**
   * 停 / 启一张券。**走确认框收理由** —— 后端要求它，且它会写进审计给商家看。
   * 不做成「点了就改」：这是改别人家的券，一次误点在领券中心是立刻可见的。
   */
  const askStatus = (x: Coupon, next: CouponStatus) =>
    confirm({
      title: next === "PAUSED" ? c.pauseCouponTitle : c.resumeCouponTitle,
      desc: x.documentNo ? `${x.name}（${x.documentNo}）` : x.name,
      danger: next === "PAUSED",
      requireReason: true,
      action: (reason) => statusMut.mutateAsync({ couponNo: x.couponNo, status: next, reason }),
    });

  const columns: Column<Coupon>[] = [
    { header: c.colCouponNo, cell: (x) => x.documentNo ?? "—", numeric: true, align: "start" },
    { header: c.colName, cell: (x) => x.name },
    { header: c.colType, cell: (x) => <StatusBadge map={typeMap} value={x.type} /> },
    { header: c.colValue, cell: (x) => couponValue(x, c), numeric: true },
    { header: c.colThreshold, cell: (x) => (x.threshold ? money(x.threshold) : c.noThreshold), numeric: true },
    {
      header: c.colBudget,
      width: "14rem",
      // 预算是唯一挡住"发着发着超支"的地方，所以给进度条而不是两个数字。
      // budget=0 是「不限」而不是「零元」—— 画成 ¥5.00 / ¥0.00 会读成已经超支，
      // 而它恰恰是「这张券没人在管支出」，两个意思相反。
      // 整格可点 = 改预算的入口（「更多」里也有一个）
      cell: (r) => (
        <button
          type="button"
          disabled={!canEdit || !!r.archivedAt}
          title={c.budgetTitle}
          className="focus-ring flex w-full items-center gap-2 rounded-field px-1 transition-colors hover:bg-accent disabled:cursor-default disabled:hover:bg-transparent"
          onClick={() => setAction({ kind: "budget", coupon: r })}
        >
          {r.budget > 0 && (
            <Progress value={r.issuedAmount} total={r.budget} warnAt={90} showText={false} className="w-20" />
          )}
          <span className="tabular-nums text-muted-foreground">
            {money(r.issuedAmount)} / {r.budget > 0 ? money(r.budget) : c.budgetUnlimited}
          </span>
        </button>
      ),
    },
    { header: c.colIssuedRedeemed, cell: (x) => `${x.issued} / ${x.redeemed}`, numeric: true },
    { header: c.colValidRange, cell: (x) => `${fmtTime(x.validFrom)} ~ ${fmtTime(x.validTo)}` },
    { header: c.colStatus, cell: (x) => <CouponStatusBadge value={x.status} /> },
    {
      header: c.colActions,
      cell: (x) => {
        // 行内只留「这个状态下最常按的那一个」（DRAFT→启用 / ACTIVE→发券 / PAUSED→恢复），
        // 其余收进「更多」——行内动作 ≤2 个是本站表格操作列的约定（见 components/README.md）。
        // 已归档的一个都不给：要先恢复，才能再启用或发出去
        const primary =
          x.archivedAt ? null : x.status === "DRAFT" ? (canEdit &&
            <Button size="sm" variant="outline" onClick={() => askStatus(x, "ACTIVE")}>{c.btnActivate}</Button>
          ) : x.status === "ACTIVE" ? (canIssue &&
            <Button size="sm" onClick={() => setAction({ kind: "issue", coupon: x })}>{c.btnIssue}</Button>
          ) : x.status === "PAUSED" ? (canEdit &&
            <Button size="sm" variant="outline" onClick={() => askStatus(x, "ACTIVE")}>{c.btnResume}</Button>
          ) : null;
        return (
          <div className="flex flex-nowrap items-center gap-2">
            {primary}
            <RowActions
              actions={[
                canEdit && !x.archivedAt && (x.type === "FULL_CUT" || x.type === "DISCOUNT") && {
                  label: c.actionEditCoupon, onSelect: () => setAction({ kind: "edit", coupon: x }),
                },
                canEdit && !x.archivedAt && { label: c.budgetTitle, onSelect: () => setAction({ kind: "budget", coupon: x }) },
                // 出事时的止损手段：券从领券中心消失、领取被拒，已领到手的不动
                canEdit && !x.archivedAt && x.status === "ACTIVE" && {
                  label: c.btnPause, onSelect: () => void askStatus(x, "PAUSED"), danger: true,
                },
                canEdit && (x.archivedAt
                  ? {
                      label: t(UNARCHIVE_LABEL_KEY),
                      onSelect: () => void confirm(unarchiveConfirm(c.entityCoupon, x.name, () => archiveMut.mutateAsync({ no: x.couponNo, restore: true }))),
                    }
                  : {
                      label: t(ARCHIVE_LABEL_KEY), danger: true,
                      onSelect: () => void confirm(archiveConfirm(c.entityCoupon, x.name, x.documentNo ?? "", () => archiveMut.mutateAsync({ no: x.couponNo, restore: false }))),
                    }),
              ]}
            />
          </div>
        );
      },
    },
  ];

  return (
    <>
      <Toolbar
        search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchCoupons}
        onAdd={() => setAction({ kind: "create" })} addLabel={c.actionNewCoupon} canAdd={canEdit}
      >
        <FilterSelect aria-label={c.filterCouponType} value={type} onChange={(v) => { setType(v); setPage(1); }} options={typeMap} allLabel={c.filterCouponTypeAll} />
        <FilterSelect aria-label={c.filterStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }} options={statusMap} allLabel={c.filterStatusAll} />
        <ShowArchivedToggle checked={showArchived} onChange={(v) => { setShowArchived(v); setPage(1); }} />
      </Toolbar>
      <PagedTable
        query={list} page={page} size={size} onPage={setPage} onSize={setSize} loading={list.isLoading}
        columns={columns} rowKey={(x) => x.couponNo} rowClassName={archivedRowClass} empty={c.emptyCoupons}
      />

      {action?.kind === "create" && <CouponFormDrawer c={c} coupon={null} onClose={close} />}
      {action?.kind === "edit" && <CouponFormDrawer c={c} coupon={action.coupon} onClose={close} />}
      {action?.kind === "issue" && <IssueCouponDialog c={c} coupon={action.coupon} onClose={close} />}
      {action?.kind === "budget" && <CouponBudgetDialog c={c} coupon={action.coupon} onClose={close} />}
      {dialog}
    </>
  );
}
