"use client";

// 社区网格（矩阵 P-2.1）：社区列表 + 开城、归属、围栏、建楼、归档。
//
// 2.1.2 开城开关、2.1.3 围栏都是**行上的字段与动作**，不拆独立菜单：
// 拆开会让运营在两个页面之间来回找同一个社区（见 TDD-ops-履约与获客 §3.1）。
import { useEffect, useState } from "react";
import { useSearchParams } from "next/navigation";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import type { Community } from "@/lib/types";
import { ShowArchivedToggle, archiveConfirm, archivedRowClass, unarchiveConfirm } from "@/components/archive";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { PagedTable } from "@/components/ui/paged-table";
import { Switch } from "@/components/ui/switch";
import { Toolbar } from "@/components/ui/toolbar";
import { BuildingDialog } from "./building-dialog";
import { DuplicatesPanel } from "./duplicates-panel";
import { FenceDialog } from "./fence-dialog";
import { RegionPicker } from "./region-picker";
import type { CommunityCopy } from "./copy";

type Copy = CommunityCopy;

const OPEN_OPTIONS = (c: Copy) => [
  { value: "1", label: c.openedYes },
  { value: "0", label: c.openedNo },
];

/**
 * 深圳九个区。**写死而不是拉整棵区划树**：这一页现在要回答的是
 * 「我批量导进来的那批在不在、对不对」，而有数据的只有深圳。
 * 多城市之后换成从「已开通区域」聚合出来的清单 —— 那时它是另一个问题，
 * 现在拉整棵树只会让运营在 2978 个区县里找那九个。
 */
const SZ_DISTRICTS = (c: Copy) => [
  { value: "440303", label: c.d440303 },
  { value: "440304", label: c.d440304 },
  { value: "440305", label: c.d440305 },
  { value: "440306", label: c.d440306 },
  { value: "440307", label: c.d440307 },
  { value: "440308", label: c.d440308 },
  { value: "440309", label: c.d440309 },
  { value: "440310", label: c.d440310 },
  { value: "440311", label: c.d440311 },
];

/**
 * 类型与来源的显示名。**取不到就原样显示码，不回落成空白** ——
 * 空白会让人以为那一行数据坏了，而实际上只是多了一个这儿还没登记的新取值。
 * 建成函数而不是常量：文案跟着语言走，模块级常量拿不到当前语言。
 */
const kindLabels = (c: Copy): Record<string, string> => ({
  ESTATE: c.kindEstate, VILLAGE: c.kindVillage, BUILDING: c.kindBuilding,
});
const sourceLabels = (c: Copy): Record<string, string> => ({
  MAP: c.sourceMap, OFFICIAL: c.sourceOfficial,
  MERCHANT: c.sourceMerchant, OPS: c.sourceOps,
});

export function GridTab({ c: cp, canEdit }: { c: Copy; canEdit: boolean }) {
  const openOptions = OPEN_OPTIONS(cp);
  const districts = SZ_DISTRICTS(cp);
  const kindLabel = kindLabels(cp);
  const sourceLabel = sourceLabels(cp);
  const sp = useSearchParams();
  const qc = useQueryClient();
  const { t } = useI18n();
  const { confirm, dialog } = useConfirm();
  const { page, setPage, size, setSize } = usePaging();
  const [keyword, setKeyword] = useState("");
  /*
   * 开城筛选**认 URL 上的 `opened`**（位置分布那一屏的「去看未开城的聚落 ›」跳过来）。
   *
   * 不认的话那个链接会跳到这一屏、却一条也不筛 —— 运营看到的是完整列表，
   * 而他刚点的是「未开城的那 1 个」：一个跳过来什么也没发生的链接，
   * 比没有链接更糟，它让人以为自己看到的就是筛过的结果。
   */
  const [opened, setOpened] = useState(sp.get("opened") ?? "");
  /**
   * 按行政区筛。**批量导入之后一个区几千条，没有它这一页没法用。**
   *
   * 选项写死深圳九个区而不是拉整棵区划树：这一页要回答的是
   * 「我导进来的那批在不在、对不对」，而现在只有深圳有数据。
   * 真到了多城市再换成从已开通区域聚合出来的清单 —— 那时它是另一个问题。
   */
  const [regionPrefix, setRegionPrefix] = useState(sp.get("region") ?? "");
  /*
   * ⚠️ **光有 useState 的初值不够。**
   *
   * 从「位置分布」点「去看未开城的聚落 ›」过来是**同一条路由**的导航，
   * 组件不会重新挂载，初值那一行根本不会再跑 —— 浏览器上验到的就是这个：
   * 页面跳过去了，筛选框还写着「全部开城状态」，四条聚落一条不少。
   * 一个跳过来什么也没发生的链接比没有链接更糟：它让人以为自己看到的就是筛过的结果。
   */
  const spOpened = sp.get("opened");
  useEffect(() => {
    if (spOpened != null) {
      setOpened(spOpened);
      setPage(1);
    }
    // setPage 来自 usePaging，恒等；只跟着 URL 变
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [spOpened]);
  const [showArchived, setShowArchived] = useState(false);
  /** 正在编辑归属的社区。null = 弹窗关着 */
  const [regionOf, setRegionOf] = useState<Community | null>(null);
  /** 正在调围栏的聚落。null = 弹窗关着 */
  const [fenceOf, setFenceOf] = useState<Community | null>(null);
  const [buildingOpen, setBuildingOpen] = useState(false);

  const communityQ = { keyword, opened, regionPrefix, showArchived, page, size };
  const communities = useQuery({
    queryKey: ["communities", communityQ],
    queryFn: () => api.listCommunities(communityQ),
  });

  const invalidate = () => {
    qc.invalidateQueries({ queryKey: ["communities"] });
    qc.invalidateQueries({ queryKey: ["pickups"] });
  };

  const openMapMut = useMutation({
    mutationFn: (prefix: string) => api.openMapCommunities(prefix),
    onSuccess: () => invalidate(),
  });

  const openMut = useMutation({
    mutationFn: (v: { communityNo: string; opened: boolean }) => api.setCommunityOpen(v.communityNo, v.opened),
    onSuccess: (x) => { invalidate(); notify.success(fill(x.opened ? cp.toastOpened : cp.toastClosed, { name: x.name })); },
  });

  const fenceMut = useMutation({
    mutationFn: (v: { communityNo: string; radiusM: number }) =>
      api.setCommunityFence(v.communityNo, v.radiusM),
    onSuccess: (x, v) => {
      invalidate();
      qc.invalidateQueries({ queryKey: ["fence-impact"] });
      setFenceOf(null);
      notify.success(fill(cp.toastFenceSaved, { name: x.name, n: v.radiusM }));
    },
  });

  const buildingMut = useMutation({
    mutationFn: (draft: { name: string; address?: string; parentNo: string }) => api.createBuilding(draft),
    onSuccess: (x, draft) => {
      invalidate();
      setBuildingOpen(false);
      notify.success(fill(cp.toastBuildingCreated, {
        name: x.name,
        parent: communities.data?.records.find((r) => r.communityNo === draft.parentNo)?.name ?? draft.parentNo,
      }));
    },
  });

  /** 已归档的行只能恢复，其余动作一律不出 */
  const editable = (x: Community) => canEdit && !x.archivedAt;

  const clearRegion = (x: Community) => void confirm({
    title: fill(cp.confirmRegionClearTitle, { name: x.name }), desc: cp.regionUnsetNote,
    danger: true, confirmText: cp.regionClear,
    action: async () => {
      await api.setCommunityRegion(x.communityNo, "");
      qc.invalidateQueries({ queryKey: ["communities"] });
      notify.success(cp.regionSaved);
    },
  });
  const archive = (x: Community) => void confirm(archiveConfirm(cp.entityCommunity, x.name, x.communityNo,
    async () => { await api.archiveCommunity(x.communityNo); invalidate(); }));
  const restore = (x: Community) => void confirm(unarchiveConfirm(cp.entityCommunity, x.name,
    async () => { await api.unarchiveCommunity(x.communityNo); invalidate(); }));

  const communityColumns: Column<Community>[] = [
    { header: cp.colCommunityNo, cell: (c) => c.communityNo, numeric: true, align: "start" },
    // 批量导入之后一个区里小区与楼栋各有几千条，混在一起就没法核对
    { header: cp.colKind, cell: (c) => kindLabel[c.kind ?? ""] ?? (c.kind ?? "—") },
    // 「机器扒进来的」与「人一条条维护的」要分得开 —— 前者是要抽查的，后者不是
    { header: cp.colSource, cell: (c) => sourceLabel[c.source ?? ""] ?? (c.source ?? "—") },
    {
      header: cp.colCommunity,
      // 楼栋要能一眼看出挂在谁下面：平铺的话「阳光里」和「阳光里 3 幢」并排两行，
      // 分不出后者在前者里面，而「框了小区就盖住里面每栋楼」正是靠这层归属成立的
      cell: (c) => (
        <span>
          {c.name}
          {c.parentNo && (
            <span className="ml-2 txt-caption text-muted-foreground">
              ← {communities.data?.records.find((r) => r.communityNo === c.parentNo)?.name ?? c.parentNo}
            </span>
          )}
        </span>
      ),
    },
    { header: cp.colCityGrid, cell: (c) => `${c.city} · ${c.grid}` },
    {
      // 未归属显示成灰字而不是空白：空白读起来像「这一列没数据」，
      // 而它其实是一个待办 —— 没挂区划的社区，按区覆盖时谁也命中不了它
      header: cp.colRegion,
      cell: (c) =>
        c.regionPath ? (
          <span className="txt-caption">{c.regionPath}</span>
        ) : (
          <span className="txt-caption text-muted-foreground">{cp.regionUnset}</span>
        ),
    },
    {
      header: cp.colOpened,
      cell: (c) => (
        <Switch
          checked={c.opened}
          disabled={!editable(c)}
          aria-label={fill(cp.ariaOpenSwitch, { name: c.name })}
          onChange={(v) => openMut.mutate({ communityNo: c.communityNo, opened: v })}
        />
      ),
    },
    {
      // 半径此前是只读的一个数：改它的接口一直都在，界面上却没有出口，
      // 要调只能找人直接改库。点进去还能先看影响，再决定改不改。
      header: cp.colRadius,
      numeric: true,
      cell: (c) =>
        editable(c) ? (
          // text-primary 是实心主色，压在卡片底上实测 2.59:1（生鲜绿/促销橙/时尚蓝都挂）
          <button type="button" className="focus-ring text-primary-ink underline-offset-2 hover:underline tabular-nums"
                  onClick={() => setFenceOf(c)}>
            {c.fenceRadius} m
          </button>
        ) : (
          <span className="tabular-nums">{c.fenceRadius} m</span>
        ),
    },
    { header: cp.colPickupCount, cell: (c) => c.pickupCount, numeric: true },
    { header: cp.colCreatedAt, cell: (c) => fmtTime(c.createdAt) },
    {
      header: cp.colActions,
      cell: (c) => (
        <div className="flex items-center gap-2">
          {editable(c) && (
            <Button size="sm" variant="ghost" onClick={() => setRegionOf(c)}>{cp.regionConfigure}</Button>
          )}
          <RowActions actions={[
            editable(c) && { label: cp.fenceConfigure, onSelect: () => setFenceOf(c) },
            canEdit && !!c.archivedAt && { label: t("archive.unlabel"), onSelect: () => restore(c) },
            editable(c) && !!c.regionCode && { label: cp.regionClear, danger: true, onSelect: () => clearRegion(c) },
            // 还挂着自提点的社区不许归档：归档后这些点会从列表消失，但货还会到
            editable(c) && {
              label: t("archive.label"), danger: true, onSelect: () => archive(c),
              disabled: c.pickupCount > 0, hint: c.pickupCount > 0 ? cp.archiveHintCommunity : undefined,
            },
          ]} />
        </div>
      ),
    },
  ];

  return (
    <>
      {/*
        疑似重复：放在社区列表的顶部，而不是再开一个 tab。
        它是「这一屏的例外情况」，不是一类新对象 —— 单开 tab 的话，
        运营只有想起来才会去点，而这件事的性质是「有就得处理」。
      */}
      <DuplicatesPanel c={cp} canMerge={canEdit} />

      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={cp.searchGrid}
        onAdd={() => setBuildingOpen(true)} addLabel={cp.buildingNew} canAdd={canEdit}>
        <FilterSelect aria-label={cp.filterOpened} value={opened} onChange={(v) => { setOpened(v); setPage(1); }} options={openOptions} allLabel={cp.filterOpenedAll} />
        <FilterSelect aria-label={cp.filterRegion} value={regionPrefix} onChange={(v) => { setRegionPrefix(v); setPage(1); }} options={districts} allLabel={cp.filterRegionAll} />
        <ShowArchivedToggle checked={showArchived} onChange={(v) => { setShowArchived(v); setPage(1); }} />
        {/* 批量开城：**只在选了区之后才给**。不选区就点，等于把全国地图导入的
            聚落一次开城 —— 后端也拒空前缀，这里是第二道，让人根本点不到那一下 */}
        {canEdit && (
          <Button
            variant="outline"
            disabled={!regionPrefix || openMapMut.isPending}
            onClick={() => confirm({
              title: cp.openMapBtn,
              desc: cp.openMapConfirm,
              action: () => openMapMut.mutateAsync(regionPrefix),
            })}
          >
            {cp.openMapBtn}
          </Button>
        )}
      </Toolbar>

      <PagedTable
        query={communities}
        page={page} size={size} onPage={setPage} onSize={setSize}
        loading={communities.isLoading}
        columns={communityColumns}
        rowKey={(c) => c.communityNo}
        rowClassName={archivedRowClass}
        empty={cp.emptyGrid}
      />

      {regionOf && <RegionPicker c={cp} community={regionOf} onClose={() => setRegionOf(null)} />}

      {fenceOf && (
        <FenceDialog
          c={cp}
          community={fenceOf}
          saving={fenceMut.isPending}
          onSave={(radiusM) => fenceMut.mutate({ communityNo: fenceOf.communityNo, radiusM })}
          onClose={() => setFenceOf(null)}
        />
      )}

      {buildingOpen && (
        <BuildingDialog
          c={cp}
          // **只列顶层聚落**：归属只做两层，楼底下不再挂楼。
          // 让已经是楼栋的出现在下拉里，运营挑了才被后端拒 —— 那是把规则藏到报错里。
          candidates={(communities.data?.records ?? []).filter((r) => !r.parentNo)}
          saving={buildingMut.isPending}
          onSave={(draft) => buildingMut.mutate(draft)}
          onClose={() => setBuildingOpen(false)}
        />
      )}
      {dialog}
    </>
  );
}
