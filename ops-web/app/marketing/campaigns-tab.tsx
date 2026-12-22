"use client";

// 活动（矩阵 P-7.2）：**商家自建的店铺活动**，不是平台投放场次（后端还没有那个对象）。
//
// 五类活动（秒杀/限时/满减/买赠/新人礼包）合成**一张表**用 type 区分：字段结构一致，
// 拆五张表会让「同一时段有哪些活动在跑」这个最常问的问题查不出来（TDD-ops-营销与评价 §2.1）。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import type { MerchantCampaign } from "@/lib/types";
import { useMerchantCampaignStatusMap, useMerchantCampaignTypeMap } from "@/components/status";
import { ARCHIVE_LABEL_KEY, ShowArchivedToggle, UNARCHIVE_LABEL_KEY, archiveConfirm, archivedRowClass, unarchiveConfirm } from "@/components/archive";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { PagedTable } from "@/components/ui/paged-table";
import { StatusBadge } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import type { MarketingCopy } from "./copy";

export function CampaignsTab({ c, canEdit }: { c: MarketingCopy; canEdit: boolean }) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const { confirm, dialog } = useConfirm();
  // 商家活动，不是平台场次 —— 两套枚举不能混用
  const typeMap = useMerchantCampaignTypeMap();
  const statusMap = useMerchantCampaignStatusMap();
  const [keyword, setKeyword] = useState("");
  const [type, setType] = useState("");
  const [status, setStatus] = useState("");
  const [showArchived, setShowArchived] = useState(false);
  const { page, setPage, size, setSize } = usePaging();

  const q = { keyword, type, status, showArchived, page, size };
  const list = useQuery({ queryKey: ["campaigns", q], queryFn: () => api.listCampaigns(q) });
  const invalidate = () => qc.invalidateQueries({ queryKey: ["campaigns"] });

  const toggle = useMutation({
    mutationFn: (v: { campaignNo: string; running: boolean; reason: string }) =>
      api.toggleCampaign(v.campaignNo, v.running, v.reason),
    onSuccess: () => { invalidate(); notify.success(c.toastCampaignToggled); },
  });
  const archiveMut = useMutation<unknown, Error, { no: string; restore: boolean }>({
    mutationFn: (v) => (v.restore ? api.unarchiveCampaign(v.no) : api.archiveCampaign(v.no)),
    onSuccess: invalidate,
  });

  /** 停 / 启商家活动。与停券同一套：理由必填，写进审计 */
  const askToggle = (x: MerchantCampaign, running: boolean) =>
    confirm({
      title: running ? c.resumeCampaignTitle : c.pauseCampaignTitle,
      desc: `${x.name}（${x.merchantNo}）`,
      danger: !running,
      requireReason: true,
      action: (reason) => toggle.mutateAsync({ campaignNo: x.campaignNo, running, reason }),
    });

  /*
   * 没有「位置」列 —— 那是场次专属的；商品数取 goodsNos 的长度，
   * 后端 CampaignVO 里一直有这个字段，此前因为类型对不上而恒为空。
   */
  const columns: Column<MerchantCampaign>[] = [
    { header: c.colCampaignNo, cell: (x) => x.documentNo ?? "—", numeric: true, align: "start" },
    { header: c.colName, cell: (x) => x.name },
    { header: c.colMerchant, cell: (x) => x.merchantNo },
    { header: c.colType, cell: (x) => <StatusBadge map={typeMap} value={x.type} /> },
    { header: c.colRange, cell: (x) => `${fmtTime(x.startAt)} ~ ${fmtTime(x.endAt)}` },
    { header: c.colSkuCount, cell: (x) => x.goodsNos?.length ?? 0, numeric: true },
    { header: c.colStatus, cell: (x) => <StatusBadge map={statusMap} value={x.status} /> },
    {
      header: c.colActions,
      /*
       * 平台对商家活动的**全部**能力就是这一个开关：看得见、能停。
       * 不能建也不能改内容 —— 那是商家自己的经营决定。
       * ENDED 的不给按钮：已经结束的活动没有「停」这回事。
       */
      cell: (x) => (canEdit ? (
        <div className="flex flex-nowrap items-center gap-2">
          {!x.archivedAt && x.status === "PAUSED" && (
            <Button size="sm" variant="outline" onClick={() => askToggle(x, true)}>{c.btnResume}</Button>
          )}
          <RowActions actions={[
            !x.archivedAt && x.status === "RUNNING" && { label: c.btnPause, danger: true, onSelect: () => void askToggle(x, false) },
            x.archivedAt
              ? {
                  label: t(UNARCHIVE_LABEL_KEY),
                  onSelect: () => void confirm(unarchiveConfirm(c.entityCampaign, x.name, () => archiveMut.mutateAsync({ no: x.campaignNo, restore: true }))),
                }
              : {
                  label: t(ARCHIVE_LABEL_KEY), danger: true,
                  onSelect: () => void confirm(archiveConfirm(c.entityCampaign, x.name, x.campaignNo, () => archiveMut.mutateAsync({ no: x.campaignNo, restore: false }))),
                },
          ]} />
        </div>
      ) : <span className="text-muted-foreground">—</span>),
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchCampaigns}>
        <FilterSelect aria-label={c.filterCampaignType} value={type} onChange={(v) => { setType(v); setPage(1); }} options={typeMap} allLabel={c.filterCampaignTypeAll} />
        <FilterSelect aria-label={c.filterStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }} options={statusMap} allLabel={c.filterStatusAll} />
        <ShowArchivedToggle checked={showArchived} onChange={(v) => { setShowArchived(v); setPage(1); }} />
      </Toolbar>
      <PagedTable
        query={list} page={page} size={size} onPage={setPage} onSize={setSize} loading={list.isLoading}
        columns={columns} rowKey={(x) => x.campaignNo} rowClassName={archivedRowClass} empty={c.emptyCampaigns}
      />
      {dialog}
    </>
  );
}
