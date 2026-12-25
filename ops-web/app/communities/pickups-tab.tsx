"use client";

// 自提点（矩阵 P-2.2）：列表 + 审核、启停、改费率、归档，每件事各自一个弹窗。
import { percentOfBp } from "@ai-shop/core/money";
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import type { PickupPoint, PickupStatus } from "@/lib/types";
import { PickupStatusBadge, PickupPointTypeBadge, usePickupStatusMap, usePickupPointTypeMap } from "@/components/status";
import { ShowArchivedToggle, archiveConfirm, archivedRowClass, unarchiveConfirm } from "@/components/archive";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { IdCell } from "@/components/ui/misc";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { CommunityCopy } from "./copy";

/** 费率以万分比存（P-2.2.4），展示成百分比 —— 运营说的是"1.5%"不是"150 个万分点"。 */
const fmtRate = percentOfBp;

export function PickupsTab({ c: cp, canEdit }: { c: CommunityCopy; canEdit: boolean }) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const { confirm, dialog } = useConfirm();
  const typeMap = usePickupPointTypeMap();
  const statusMap = usePickupStatusMap();
  const { page, setPage, size, setSize } = usePaging();
  const [keyword, setKeyword] = useState("");
  const [type, setType] = useState("");
  const [status, setStatus] = useState("");
  const [showArchived, setShowArchived] = useState(false);
  /** 正在改费率的自提点。null = 弹窗关着 */
  const [feeOf, setFeeOf] = useState<PickupPoint | null>(null);

  const pickupQ = { keyword, type, status, showArchived, page, size };
  const pickups = useQuery({ queryKey: ["pickups", pickupQ], queryFn: () => api.listPickups(pickupQ) });

  const invalidate = () => {
    qc.invalidateQueries({ queryKey: ["communities"] });
    qc.invalidateQueries({ queryKey: ["pickups"] });
  };
  const statusMut = useMutation({
    mutationFn: (v: { pickupNo: string; status: PickupStatus }) => api.setPickupStatus(v.pickupNo, v.status),
    onSuccess: () => { invalidate(); notify.success(cp.toastPickupStatus); },
  });

  /** 已归档的行只能恢复，其余动作一律不出 */
  const editable = (p: PickupPoint) => canEdit && !p.archivedAt;

  // 自建点裁决（P1）。通过走普通确认；驳回要理由 —— 它原样回给商家
  const approve = (p: PickupPoint) => void confirm({
    title: fill(cp.pickupApproveTitle, { name: p.name }),
    desc: p.latE6 == null ? cp.pickupNoCoords : `${p.address}`,
    confirmText: cp.btnPickupApprove,
    action: async () => {
      await api.decidePickup(p.pickupNo, true, undefined);
      invalidate();
      notify.success(cp.toastPickupApproved);
    },
  });
  const reject = (p: PickupPoint) => void confirm({
    title: fill(cp.pickupRejectTitle, { name: p.name }),
    desc: cp.pickupRejectDesc,
    danger: true, requireReason: true, confirmText: cp.btnPickupReject,
    action: async (reason) => {
      await api.decidePickup(p.pickupNo, false, reason);
      invalidate();
      notify.success(cp.toastPickupRejected);
    },
  });
  const suspend = (p: PickupPoint) => void confirm({
    title: fill(cp.confirmSuspendTitle, { name: p.name }), desc: cp.confirmPauseDesc,
    danger: true, confirmText: cp.btnSuspend,
    action: () => statusMut.mutateAsync({ pickupNo: p.pickupNo, status: "SUSPENDED" }),
  });
  const archive = (p: PickupPoint) => void confirm(archiveConfirm(cp.entityPickup, p.name, p.pickupNo,
    async () => { await api.archivePickup(p.pickupNo); invalidate(); }));
  const restore = (p: PickupPoint) => void confirm(unarchiveConfirm(cp.entityPickup, p.name,
    async () => { await api.unarchivePickup(p.pickupNo); invalidate(); }));

  const pickupColumns: Column<PickupPoint>[] = [
    { header: cp.colPickupNo, cell: (p) => <IdCell value={p.pickupNo} />, numeric: true, align: "start" },
    { header: cp.colName, cell: (p) => p.name },
    { header: cp.colType, cell: (p) => <PickupPointTypeBadge value={p.type} /> },
    { header: cp.colCommunity, cell: (p) => p.communityName },
    { header: cp.colCarrier, cell: (p) => p.merchantName ?? "—" },
    { header: cp.colTimes, cell: (p) => `${p.arriveTime} / ${p.openHours}` },
    {
      header: cp.colFeeRate,
      numeric: true,
      cell: (p) =>
        p.type === "NEIGHBOR" ? (
          // 零报酬是规则不是"还没配"，所以写清楚而不是留空
          <span className="text-muted-foreground">{cp.zeroFee}</span>
        ) : (
          <button
            type="button"
            disabled={!editable(p)}
            className="focus-ring rounded-field px-1 tabular-nums transition-colors hover:bg-accent disabled:cursor-default disabled:hover:bg-transparent"
            onClick={() => setFeeOf(p)}
          >
            {fmtRate(p.serviceFeeRate)}
          </button>
        ),
    },
    { header: cp.colStatus, cell: (p) => <PickupStatusBadge value={p.status} /> },
    {
      header: cp.colActions,
      cell: (p) => (
        <div className="flex items-center gap-2">
          {p.status === "REJECTED" && !p.archivedAt && (
            <span className="txt-caption text-muted-foreground">{p.rejectReason}</span>
          )}
          {/* 只出**当前状态允许**的那一个迁移（合法迁移表见 lib/types/community.ts） */}
          {editable(p) && p.status === "PENDING" && (
            <Button size="sm" variant="ghost" onClick={() => approve(p)}>{cp.btnPickupApprove}</Button>
          )}
          {editable(p) && p.status === "SUSPENDED" && (
            <Button size="sm" variant="ghost" onClick={() => statusMut.mutate({ pickupNo: p.pickupNo, status: "ACTIVE" })}>{cp.btnActivate}</Button>
          )}
          {editable(p) && p.status === "MIGRATING" && (
            <Button size="sm" variant="ghost" onClick={() => statusMut.mutate({ pickupNo: p.pickupNo, status: "SUSPENDED" })}>{cp.btnFinishMigrate}</Button>
          )}
          <RowActions actions={[
            editable(p) && p.type !== "NEIGHBOR" && { label: cp.feeEdit, onSelect: () => setFeeOf(p) },
            canEdit && !!p.archivedAt && { label: t("archive.unlabel"), onSelect: () => restore(p) },
            editable(p) && p.status === "PENDING" && { label: cp.btnPickupReject, danger: true, onSelect: () => reject(p) },
            editable(p) && p.status === "ACTIVE" && { label: cp.btnSuspend, danger: true, onSelect: () => suspend(p) },
            editable(p) && { label: t("archive.label"), danger: true, onSelect: () => archive(p) },
          ]} />
        </div>
      ),
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={cp.searchPickup}>
        <FilterSelect aria-label={cp.filterType} value={type} onChange={(v) => { setType(v); setPage(1); }} options={typeMap} allLabel={cp.filterTypeAll} />
        <FilterSelect aria-label={cp.filterStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }} options={statusMap} allLabel={cp.filterStatusAll} />
        <ShowArchivedToggle checked={showArchived} onChange={(v) => { setShowArchived(v); setPage(1); }} />
      </Toolbar>
      <PagedTable
        query={pickups}
        page={page} size={size} onPage={setPage} onSize={setSize}
        loading={pickups.isLoading}
        columns={pickupColumns}
        rowKey={(p) => p.pickupNo}
        rowClassName={archivedRowClass}
        empty={cp.emptyPickup}
      />

      {feeOf && (
        <FeeDialog c={cp} pickup={feeOf} onClose={() => setFeeOf(null)}
          onDone={() => { invalidate(); setFeeOf(null); notify.success(cp.toastFeeSaved); }} />
      )}
      {dialog}
    </>
  );
}

function FeeDialog({ c, pickup, onClose, onDone }: {
  c: CommunityCopy; pickup: PickupPoint; onClose: () => void; onDone: () => void;
}) {
  const [value, setValue] = useState(String(pickup.serviceFeeRate));
  const save = useMutation({
    mutationFn: () => api.setPickupServiceFee(pickup.pickupNo, Number(value)),
    onSuccess: onDone,
  });
  return (
    <FormDialog open title={c.feeEdit} desc={`${pickup.name} · ${pickup.pickupNo}`} onClose={onClose}
      submitText={c.save} submitting={save.isPending} onSubmit={() => save.mutate()}
      // 空着会被当成 0 提交，等于免掉这个点的费率
      disabled={!value.trim() || !Number.isFinite(Number(value))}>
      <div className="space-y-1">
        <Label htmlFor="pk-fee" required>{c.ariaFeeRate}</Label>
        <Input id="pk-fee" className="w-full" value={value} onChange={(e) => setValue(e.target.value)} />
      </div>
    </FormDialog>
  );
}
