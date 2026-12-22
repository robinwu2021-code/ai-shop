"use client";

// 首页推荐 = 内容位（矩阵 P-7.3）。启停在行内开关，其余字段在 slot-form-drawer。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import type { ContentSlot } from "@/lib/types";
import { useSlotKindMap } from "@/components/status";
import { ArchiveActions, ShowArchivedToggle, archiveConfirm, archivedRowClass, unarchiveConfirm } from "@/components/archive";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { type Column } from "@/components/ui/data-table";
import { FilterSelect } from "@/components/ui/filter-select";
import { PagedTable } from "@/components/ui/paged-table";
import { StatusBadge } from "@/components/ui/status-badge";
import { Switch } from "@/components/ui/switch";
import { Toolbar } from "@/components/ui/toolbar";
import type { MarketingCopy } from "./copy";
import { SlotFormDrawer } from "./slot-form-drawer";

export function SlotsTab({ c, canEdit }: { c: MarketingCopy; canEdit: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const kindMap = useSlotKindMap();
  const [keyword, setKeyword] = useState("");
  const [kind, setKind] = useState("");
  const [showArchived, setShowArchived] = useState(false);
  const { page, setPage, size, setSize } = usePaging();
  /** slot 为 null = 新建 */
  const [editing, setEditing] = useState<{ slot: ContentSlot | null } | null>(null);

  const q = { keyword, kind, showArchived, page, size };
  const list = useQuery({ queryKey: ["slots", q], queryFn: () => api.listContentSlots(q) });
  const invalidate = () => qc.invalidateQueries({ queryKey: ["slots"] });

  const enable = useMutation({
    mutationFn: (v: { slotNo: string; enabled: boolean }) => api.setSlotEnabled(v.slotNo, v.enabled),
    onSuccess: () => { invalidate(); notify.success(c.toastSlotStatus); },
  });
  const archiveMut = useMutation<unknown, Error, { no: string; restore: boolean }>({
    mutationFn: (v) => (v.restore ? api.unarchiveSlot(v.no) : api.archiveSlot(v.no)),
    onSuccess: invalidate,
  });

  const columns: Column<ContentSlot>[] = [
    { header: c.colSlotNo, cell: (s) => s.slotNo, numeric: true, align: "start" },
    { header: c.colTitle, cell: (s) => s.title },
    { header: c.colPosition, cell: (s) => <StatusBadge map={kindMap} value={s.kind} /> },
    { header: c.colSort, cell: (s) => s.sort, numeric: true },
    // 空 = 全部社区。写"全部社区"而不是留空：留空会被读成"还没配"
    { header: c.colCommunities, cell: (s) => (s.communityNos.length ? s.communityNos.join("、") : c.allCommunities) },
    // 只有首页楼层有内容；另两种在 C 端还没有承接位，写「—」而不是 0，
    // 0 会被读成「配了但空着」，而它其实是「这种形态本来就不带货」
    { header: c.colSlotGoods, cell: (s) => (s.kind === "HOME_FLOOR" ? s.goodsNos.length : "—"), numeric: true },
    { header: c.colOnOffline, cell: (s) => `${fmtTime(s.onlineAt)} ~ ${fmtTime(s.offlineAt)}` },
    {
      header: c.colEnabled,
      cell: (s) => (
        <Switch
          checked={s.enabled}
          disabled={!canEdit || !!s.archivedAt}
          aria-label={fill(c.ariaEnable, { title: s.title })}
          onChange={(v) => enable.mutate({ slotNo: s.slotNo, enabled: v })}
        />
      ),
    },
    {
      header: c.colActions,
      cell: (s) => (
        <ArchiveActions
          archived={!!s.archivedAt}
          canWrite={canEdit}
          onArchive={() => void confirm(archiveConfirm(c.entitySlot, s.title, s.slotNo, () => archiveMut.mutateAsync({ no: s.slotNo, restore: false })))}
          onUnarchive={() => void confirm(unarchiveConfirm(c.entitySlot, s.title, () => archiveMut.mutateAsync({ no: s.slotNo, restore: true })))}
          actions={<Button size="sm" variant="ghost" onClick={() => setEditing({ slot: s })}>{c.actionEdit}</Button>}
        />
      ),
    },
  ];

  return (
    <>
      <Toolbar
        search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchSlots}
        onAdd={() => setEditing({ slot: null })} addLabel={c.actionNewSlot} canAdd={canEdit}
      >
        <FilterSelect aria-label={c.filterKind} value={kind} onChange={(v) => { setKind(v); setPage(1); }} options={kindMap} allLabel={c.filterKindAll} />
        <ShowArchivedToggle checked={showArchived} onChange={(v) => { setShowArchived(v); setPage(1); }} />
      </Toolbar>
      <PagedTable
        query={list} page={page} size={size} onPage={setPage} onSize={setSize} loading={list.isLoading}
        columns={columns} rowKey={(s) => s.slotNo} rowClassName={archivedRowClass} empty={c.emptySlots}
      />
      {editing && <SlotFormDrawer c={c} slot={editing.slot} onClose={() => setEditing(null)} />}
      {dialog}
    </>
  );
}
