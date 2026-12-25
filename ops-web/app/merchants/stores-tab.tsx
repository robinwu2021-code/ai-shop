"use client";

// 门店档案（矩阵 P-11.2.1）。
//
// 为什么它在「商家治理」下而不是「门店主页」下：门店主页那一域管的是**门面内容**
// （店招、公告、店铺码、获客），这一页管的是**主体的下一层实体** ——
// 谁开的、在哪、按什么模式结算、钱进哪个号、还在不在营业。
// 两者读的是同一张 `mch_store`，但回答的是完全不同的问题。
//
// **只读为主**：门店资料、价格、库存运营一律不改 —— 平台的边界是「裁、定、兜」，
// 不替商家运营。写动作只有解除下线、停业 / 恢复、关店，都在操作列「更多」里走确认；
// 强制下线那一侧在「违规处置与封禁」，因为处置动作与它的留痕必须是同一次提交。
import { useState, type ReactNode } from "react";
import { useSearchParams } from "next/navigation";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { isApiError } from "@/lib/api/error";
import { notify } from "@/lib/notify";
import { storeStateOf } from "@ai-shop/core/store-state";
import { closeBlockersOf, type StoreCloseBlocker } from "@/lib/store-state";
import type { StoreGovern } from "@/lib/types";
import { useCan } from "@/lib/use-can";
import { fill, useCopy } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect, TextFilter } from "@/components/ui/filter-select";
import { IdCell } from "@/components/ui/misc";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { MerchantsCopy as Copy } from "./copy";
import { FOOD_CAPABILITY_COPY } from "./food-capability-copy";
import { FoodCapabilityDrawer } from "./food-capability-drawer";
import { STORE_REVIEW_COPY } from "./operational-review-copy";
import {
  StoreCloseBlockedDrawer, StoreDetailDrawer, StoreOrdersDrawer, StoreReachDrawer, StoreReviewDrawer, StoreStateBadge, StoreStatsDrawer,
} from "./store-drawers";

const MODE_OPTIONS = (c: Copy) => [
  { value: "SELF_OPERATED", label: c.stModeSelf },
  { value: "THIRD_PARTY", label: c.stModeThird },
];

/** 同一时刻只开一个抽屉 */
type DrawerState =
  | { mode: "view" | "stats" | "orders" | "review" | "reach" | "food"; store: StoreGovern }
  | { mode: "blocked"; store: StoreGovern; blockers: StoreCloseBlocker[] };

export function StoresTab({ c, detailActions }: { c: Copy; detailActions?: (store: StoreGovern) => ReactNode }) {
  const qc = useQueryClient();
  const allow = useCan();
  const review = useCopy(STORE_REVIEW_COPY);
  const food = useCopy(FOOD_CAPABILITY_COPY);
  const modeOptions = MODE_OPTIONS(c);

  const [keyword, setKeyword] = useState("");
  const [lifecycle, setLifecycle] = useState("");
  const [businessState, setBusinessState] = useState("");
  const [offline, setOffline] = useState("");
  const [accepting, setAccepting] = useState("");
  const [businessMode, setBusinessMode] = useState("");
  /*
   * 主体号可以由 URL 带进来（商家详情里的「看这家的门店」跳过来，P-11.2.1a）。
   * **只当初值**，之后跟着输入框走 —— 否则运营清空输入框还筛着，
   * 而页面上看起来没有任何筛选条件。
   */
  const sp = useSearchParams();
  const [merchantNo, setMerchantNo] = useState(sp.get("merchantNo") ?? "");
  // 连锁详情里「在门店列表查看」带连锁号过来（n_base 四域 WP7）；同样只当初值
  const [chainNo, setChainNo] = useState(sp.get("chainNo") ?? "");
  const [communityNo, setCommunityNo] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [drawer, setDrawer] = useState<DrawerState | null>(null);
  const closeDrawer = () => setDrawer(null);

  const canBan = allow("merchant:merchant:ban");
  const canReadFood = allow("system:industry:read");

  const q = {
    keyword, businessMode, merchantNo, page, size, communityNo: communityNo || undefined, chainNo: chainNo || undefined,
    lifecycle: lifecycle || undefined, businessState: businessState || undefined,
    offline: offline ? offline === "true" : undefined,
    acceptingOrders: accepting ? accepting === "true" : undefined,
  };
  const list = useQuery({ queryKey: ["stores-govern", q], queryFn: () => api.listStores(q) });

  /*
   * 社区目录（P-11.2.1b）。只取启用中的 —— 归档的小区不该还能被当筛选项，
   * 选了只会得到一份空列表而看不出原因。
   */
  const communities = useQuery({
    queryKey: ["communities", "for-store-filter"],
    queryFn: () => api.listCommunities({ page: 1, size: 200 }),
  });

  /*
   * 平台动作三个维度：下线（解除）、营业（停业 / 恢复）、生命周期（关店）。
   * 都走确认框，确认框自己跑完；走 useMutation 是为了失败时有统一的错误提示。
   */
  const { confirm, dialog } = useConfirm();
  const afterWrite = () => qc.invalidateQueries({ queryKey: ["stores-govern"] });
  const restoreMut = useMutation({
    mutationFn: (storeNo: string) => api.restoreStore(storeNo),
    onSuccess: () => {
      void afterWrite();
      // 门店被压下时货架也被撤了，恢复后商品池那边的投影跟着变
      qc.invalidateQueries({ queryKey: ["goods-pool"] });
      notify.success(c.stToastRestored);
    },
  });
  const businessMut = useMutation({
    mutationFn: (v: { storeNo: string; to: "OPEN" | "PAUSED"; reason: string }) => api.setStoreBusinessState(v.storeNo, v.to, v.reason),
    onSuccess: (_, v) => { void afterWrite(); notify.success(v.to === "OPEN" ? c.stToastResumed : c.stToastPaused); },
  });
  const closeMut = useMutation({
    mutationFn: (v: { storeNo: string; reason: string }) => api.closeStore(v.storeNo, v.reason),
    onSuccess: () => { void afterWrite(); notify.success(c.stToastClosed); },
  });

  const askRestore = (s: StoreGovern) => void confirm({
    title: fill(c.stRestoreTitle, { name: s.name }), desc: c.stRestoreDesc,
    action: () => restoreMut.mutateAsync(s.storeNo),
  });
  const askPauseOrResume = (s: StoreGovern) => {
    const paused = storeStateOf(s).businessState === "PAUSED";
    void confirm({
      title: paused ? c.stResumeTitle : c.stPauseTitle, desc: `${s.name} · ${s.storeNo}`,
      danger: !paused, requireReason: true, reasonHint: c.stReasonPh,
      action: (reason) => businessMut.mutateAsync({ storeNo: s.storeNo, to: paused ? "OPEN" : "PAUSED", reason }),
    });
  };
  const askClose = (s: StoreGovern) => void confirm({
    title: c.stCloseTitle, desc: `${s.name} · ${s.storeNo} — ${c.stCloseHint}`, danger: true, requireReason: true, reasonHint: c.stReasonPh,
    action: async (reason) => {
      try {
        await closeMut.mutateAsync({ storeNo: s.storeNo, reason });
      } catch (e) {
        // 前置检查不过（70111）带清单：收起确认框、把清单摊开；其余失败留在框里可再试
        const blockers = isApiError(e) ? closeBlockersOf(e.data) : [];
        if (!blockers.length) throw e;
        setDrawer({ mode: "blocked", store: s, blockers });
      }
    },
  });

  const columns: Column<StoreGovern>[] = [
    { header: c.stColNo, cell: (s) => <IdCell value={s.storeNo} />, numeric: true, align: "start" },
    {
      header: c.stColName,
      cell: (s) => (
        <span className="flex items-center gap-2">
          {s.name}
          {s.isDefault && <Badge tone="muted">{c.stIsDefault}</Badge>}
        </span>
      ),
    },
    { header: c.stColMerchant, cell: (s) => s.merchantName },
    {
      // 直营 / 加盟由后端按集团判（StoreChainPort），这里只转述；不在连锁的店没有品牌
      header: c.stColChain,
      cell: (s) => s.chain
        ? <span className="flex items-center gap-2">{s.chain.name}<Badge tone={s.chain.ownership === "DIRECT" ? "success" : "info"}>{s.chain.ownership === "DIRECT" ? c.stChainDirect : c.stChainFranchise}</Badge></span>
        : <span className="text-muted-foreground">{c.stNoChain}</span>,
    },
    { header: c.stColStatus, cell: (s) => <StoreStateBadge c={c} store={s} /> },
    {
      header: c.stColMode,
      cell: (s) => (s.businessMode === "SELF_OPERATED"
        ? <Badge tone="warning">{c.stModeSelf}</Badge>
        : <Badge tone="success">{c.stModeThird}</Badge>),
    },
    {
      // 空**不是「没配」，是「用主体默认收款号」** —— 显示成空白会被读成前者，
      // 然后有人去给这家店补一个它本来就不需要的收款号
      header: c.stColPayMerchant,
      cell: (s) => s.payMerchantNo ?? <span className="text-muted-foreground">{c.stPayFallback}</span>,
    },
    {
      header: c.stColActions,
      cell: (s) => {
        const st = storeStateOf(s);
        const canAct = canBan && st.lifecycle !== "CLOSED";
        return (
          <div className="flex items-center gap-2">
            <Button size="sm" variant="ghost" onClick={() => setDrawer({ mode: "view", store: s })}>{c.stDetail}</Button>
            <RowActions actions={[
              { label: c.stSecStats, onSelect: () => setDrawer({ mode: "stats", store: s }) },
              { label: c.stTabOrders, onSelect: () => setDrawer({ mode: "orders", store: s }) },
              { label: review.title, onSelect: () => setDrawer({ mode: "review", store: s }) },
              { label: c.stSecReach, onSelect: () => setDrawer({ mode: "reach", store: s }) },
              canReadFood && { label: food.title, onSelect: () => setDrawer({ mode: "food", store: s }) },
              canAct && st.offline && { label: c.stBtnRestore, onSelect: () => askRestore(s) },
              canAct && st.businessState === "PAUSED" && { label: c.stBtnResume, onSelect: () => askPauseOrResume(s) },
              canAct && st.businessState !== "PAUSED" && { label: c.stBtnPause, danger: true, onSelect: () => askPauseOrResume(s) },
              canAct && { label: c.stBtnClose, danger: true, onSelect: () => askClose(s) },
            ]} />
          </div>
        );
      },
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.stSearchPh}>
        {/*
          用 <TextFilter> 而不是裸 <Input>：这个值直接进 queryKey，
          裸 <Input> 会每敲一个字符发一次请求，而且它的选中态不进筛选回显 ——
          旁边三个 <FilterSelect> 都出 chip，只有这一个不出，最容易被当成「我没筛」。
        */}
        <TextFilter
          className="w-52" aria-label={c.stFilterMerchant} placeholder={c.stFilterMerchantPh}
          value={merchantNo} onChange={(v) => { setMerchantNo(v); setPage(1); }}
        />
        <TextFilter
          className="w-40" aria-label={c.stFilterChain} placeholder={c.stFilterChainPh}
          value={chainNo} onChange={(v) => { setChainNo(v); setPage(1); }}
        />
        {/* 三维各一个筛选：合成一个「状态」筛不出「下线且停业」这种组合 */}
        <FilterSelect
          aria-label={c.stFilterLifecycle} value={lifecycle} allLabel={c.stFilterLifecycleAll}
          options={[
            { value: "PENDING_OPEN", label: review.pending },
            { value: "ACTIVE", label: c.stLifecycleActive },
            { value: "DISABLED", label: c.stStatusDisabled },
            { value: "CLOSED", label: c.stStatusClosed },
          ]}
          onChange={(v) => { setLifecycle(v); setPage(1); }}
        />
        <FilterSelect
          aria-label={c.stFilterBusiness} value={businessState} allLabel={c.stFilterBusinessAll}
          options={[{ value: "OPEN", label: c.stBusinessOpen }, { value: "PAUSED", label: c.stStatusPaused }]}
          onChange={(v) => { setBusinessState(v); setPage(1); }}
        />
        <FilterSelect
          aria-label={c.stFilterOffline} value={offline} allLabel={c.stFilterOfflineAll}
          options={[{ value: "true", label: c.stOfflineYes }, { value: "false", label: c.stOfflineNo }]}
          onChange={(v) => { setOffline(v); setPage(1); }}
        />
        <FilterSelect
          aria-label={c.stFilterAccepting} value={accepting} allLabel={c.stFilterAcceptingAll}
          options={[{ value: "true", label: c.stAcceptingYes }, { value: "false", label: c.stAcceptingNo }]}
          onChange={(v) => { setAccepting(v); setPage(1); }}
        />
        <FilterSelect
          aria-label={c.stFilterMode} value={businessMode} allLabel={c.stFilterModeAll}
          options={modeOptions} onChange={(v) => { setBusinessMode(v); setPage(1); }}
        />
        {/* BD 的问题是「这个片区有哪些店」，片区就是他跑的单位 */}
        <FilterSelect
          aria-label={c.stFilterCommunity} value={communityNo} allLabel={c.stFilterCommunityAll}
          options={(communities.data?.records ?? []).map((x) => ({ value: x.communityNo, label: x.name }))}
          onChange={(v) => { setCommunityNo(v); setPage(1); }}
        />
      </Toolbar>

      <PagedTable
        query={list}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={list.isLoading}
        columns={columns}
        rowKey={(s) => s.storeNo}
        empty={c.stEmpty}
      />

      {drawer?.mode === "view" && <StoreDetailDrawer c={c} store={drawer.store} actions={detailActions?.(drawer.store)} onClose={closeDrawer} />}
      {drawer?.mode === "stats" && <StoreStatsDrawer c={c} store={drawer.store} onClose={closeDrawer} />}
      {drawer?.mode === "orders" && <StoreOrdersDrawer c={c} store={drawer.store} onClose={closeDrawer} />}
      {drawer?.mode === "review" && <StoreReviewDrawer store={drawer.store} onClose={closeDrawer} />}
      {drawer?.mode === "reach" && <StoreReachDrawer c={c} store={drawer.store} onClose={closeDrawer} />}
      {drawer?.mode === "food" && <FoodCapabilityDrawer store={drawer.store} onClose={closeDrawer} />}
      {drawer?.mode === "blocked" && <StoreCloseBlockedDrawer c={c} store={drawer.store} blockers={drawer.blockers} onClose={closeDrawer} />}
      {dialog}
    </>
  );
}
