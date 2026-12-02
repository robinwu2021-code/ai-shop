"use client";

// 门店档案（矩阵 P-11.2.1）。
//
// 为什么它在「商家治理」下而不是「门店主页」下：门店主页那一域管的是**门面内容**
// （店招、公告、店铺码、获客），这一页管的是**主体的下一层实体** ——
// 谁开的、在哪、按什么模式结算、钱进哪个号、还在不在营业。
// 两者读的是同一张 `mch_store`，但回答的是完全不同的问题。
//
// **只读为主**：门店资料、价格、库存运营一律不改 —— 平台的边界是「裁、定、兜」，
// 不替商家运营。唯一的写动作是解除强制下线；压下那一侧在「违规处置与封禁」，
// 因为处置动作与它的留痕必须是同一次提交。
import { useState, type ReactNode } from "react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import { usePaging } from "@/lib/use-paging";
import { fmtTime, money } from "@/lib/utils";
import type { Order, StoreGovern, StoreStats } from "@/lib/types";
import { closeBlockersOf, storeStateLabel, storeStateOf, type StoreCloseBlocker, type StoreStateLabel } from "@/lib/store-state";
import { isApiError } from "@/lib/api/error";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { FilterSelect, TextFilter } from "@/components/ui/filter-select";
import { Input } from "@/components/ui/input";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { PagedTable } from "@/components/ui/paged-table";
import { ErrorState, IdCell, Skeleton } from "@/components/ui/misc";
import { Tabs } from "@/components/ui/tabs";
import { OrderStatusBadge, useOrderStatusMap } from "@/components/status";
import { useI18n } from "@/lib/i18n";
import type { MerchantsCopy as Copy } from "./copy";
import { useCopy } from "@/lib/use-copy";
import { STORE_REVIEW_COPY } from "./operational-review-copy";
import { OperationalReview } from "./operational-review";

/**
 * 门店状态三维（TDD-门店状态三维拆分）合成一个展示标签，**不能压成「营业 / 停业」两档**：
 * 商家停用是商家自己关的，强制下线与停业是平台压下的 —— 运营对这几种要做的事不同。
 * 优先级：已关店 → 已下线 → 商家停用 → 待开业 → 停业 → 套餐只读 → 营业中。
 */
const useStatusMap = (c: Copy, pending: string): StatusMap<StoreStateLabel> => ({
  OPEN: { label: c.stStatusActive, tone: "success" },
  PENDING_OPEN: { label: pending, tone: "warning" },
  PAUSED: { label: c.stStatusPaused, tone: "warning" },
  PLAN_SUSPENDED: { label: c.stStatusPlan, tone: "muted" },
  DISABLED: { label: c.stStatusDisabled, tone: "muted" },
  OFFLINE: { label: c.stStatusSuspended, tone: "danger" },
  CLOSED: { label: c.stStatusClosed, tone: "muted" },
});

/** 列表与详情里的状态徽标：停业带上原因（运营暂停 / 主体冻结） */
function StoreStateBadge({ c, map, store }: { c: Copy; map: StatusMap<StoreStateLabel>; store: StoreGovern }) {
  const st = storeStateOf(store);
  const label = storeStateLabel(st);
  if (label === "PAUSED" && st.pauseReason) {
    const text = st.pauseReason === "ENTITY_FROZEN" ? c.stStatusPausedFrozen : c.stStatusPausedOps;
    return <StatusBadge map={{ ...map, PAUSED: { ...map.PAUSED, label: text } }} value={label} />;
  }
  return <StatusBadge map={map} value={label} />;
}

const blockerText = (c: Copy, b: StoreCloseBlocker) =>
  b.type === "OPEN_ORDERS" ? fill(c.stBlockerOpenOrders, { n: b.count })
    : b.type === "OPEN_AFTER_SALES" ? fill(c.stBlockerAfterSales, { n: b.count })
      : fill(c.stBlockerOther, { type: b.type, n: b.count });

const MODE_OPTIONS = (c: Copy) => [
  { value: "SELF_OPERATED", label: c.stModeSelf },
  { value: "THIRD_PARTY", label: c.stModeThird },
];

export function StoresTab({ c, detailActions }: { c: Copy; detailActions?: (store: StoreGovern) => ReactNode }) {
  const qc = useQueryClient();
  const i18n = useI18n();
  const allow = useCan();
  const statusMap = useStatusMap(c, useCopy(STORE_REVIEW_COPY).pending);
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
  const [current, setCurrent] = useState<StoreGovern | null>(null);
  /** 抽屉页签：门店档案 / 经营状况 / 订单 / 经营审核 / 覆盖与取货。换一家店时回到档案 */
  const [panel, setPanel] = useState<"summary" | "stats" | "orders" | "review" | "reach">("summary");
  const review = useCopy(STORE_REVIEW_COPY);

  const canBan = allow("merchant:merchant:ban");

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
   * 门店详情（P-11.2.1c）：覆盖社区 / 挂靠自提点 / 扫码数，只在打开「覆盖与取货」时取。
   */
  const detail = useQuery({
    queryKey: ["store-detail", current?.storeNo],
    queryFn: () => api.getStore(current!.storeNo),
    enabled: !!current && panel === "reach",
  });

  /*
   * 经营状况是另一个域（trade）的统计，只在打开「经营状况」时取 —— 详情摘要里不放统计。
   */
  const stats = useQuery({
    queryKey: ["store-stats", current?.storeNo],
    queryFn: () => api.getStoreStats(current!.storeNo),
    enabled: !!current && panel === "stats",
  });

  const restore = useMutation({
    mutationFn: (storeNo: string) => api.restoreStore(storeNo),
    onSuccess: (s) => {
      qc.invalidateQueries({ queryKey: ["stores-govern"] });
      // 门店被压下时货架也被撤了，恢复后商品池那边的投影跟着变
      qc.invalidateQueries({ queryKey: ["goods-pool"] });
      setCurrent(s);
      notify.success(c.stToastRestored);
    },
  });

  /*
   * 停业 / 恢复营业 / 关店（O-D2-10/11/14）：都要写原因，弹窗自己跑完。
   * 关店前置检查不过时后端回 70111 + 清单，留在抽屉里让运营看到卡在哪。
   */
  const { confirm, dialog } = useConfirm();
  const [blockers, setBlockers] = useState<StoreCloseBlocker[]>([]);
  const afterWrite = (s: StoreGovern, toast: string) => {
    qc.invalidateQueries({ queryKey: ["stores-govern"] });
    setCurrent(s);
    notify.success(toast);
  };
  const pauseOrResume = (s: StoreGovern) => {
    const paused = storeStateOf(s).businessState === "PAUSED";
    void confirm({
      title: paused ? c.stResumeTitle : c.stPauseTitle,
      danger: !paused, requireReason: true, reasonHint: c.stReasonPh,
      action: async (reason) => afterWrite(
        await api.setStoreBusinessState(s.storeNo, paused ? "OPEN" : "PAUSED", reason),
        paused ? c.stToastResumed : c.stToastPaused),
    });
  };
  const close = (s: StoreGovern) => {
    setBlockers([]);
    void confirm({
      title: c.stCloseTitle, desc: c.stCloseHint, danger: true, requireReason: true, reasonHint: c.stReasonPh,
      action: async (reason) => {
        try {
          afterWrite(await api.closeStore(s.storeNo, reason), c.stToastClosed);
        } catch (e) {
          if (isApiError(e)) setBlockers(closeBlockersOf(e.data));
          throw e;
        }
      },
    });
  };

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
    { header: c.stColStatus, cell: (s) => <StoreStateBadge c={c} map={statusMap} store={s} /> },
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
      cell: (s) => <Button size="sm" variant="ghost" onClick={() => { setPanel("summary"); setCurrent(s); }}>{c.stDetail}</Button>,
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

      <Drawer
        open={!!current}
        onOpenChange={(o) => { if (!o) { setCurrent(null); setPanel("summary"); setBlockers([]); } }}
        title={current?.name ?? ""}
        desc={current ? `${current.storeNo} · ${current.merchantName}` : undefined}
        // 订单页签里嵌一张表：按「列表与抽屉」规范取 720 档
        width="w-[720px]"
        footer={current && canBan && storeStateOf(current).lifecycle !== "CLOSED" ? (
          <>
            <Button variant="outline" onClick={() => { setCurrent(null); setPanel("summary"); }}>{i18n.t("common.cancel")}</Button>
            {/* 三个动作三个维度：关店（生命周期）、停业 / 恢复（营业）、解除下线（下线） */}
            <Button variant="outline" onClick={() => close(current)}>{c.stBtnClose}</Button>
            <Button variant="outline" onClick={() => pauseOrResume(current)}>
              {storeStateOf(current).businessState === "PAUSED" ? c.stBtnResume : c.stBtnPause}
            </Button>
            {storeStateOf(current).offline && (
              <Button loading={restore.isPending} onClick={() => restore.mutate(current.storeNo)}>{c.stBtnRestore}</Button>
            )}
          </>
        ) : null}
      >
        {current && (
          <div>
            {/*
              一个抽屉、多个页签（规范：不叠抽屉）。经营数、覆盖、审核仍只在切到对应页签时才请求。
            */}
            <Tabs value={panel} onChange={(k) => setPanel(k as typeof panel)} tabs={[
              { key: "summary", label: c.stTabBasic },
              { key: "stats", label: c.stSecStats },
              { key: "orders", label: c.stTabOrders },
              { key: "review", label: review.title },
              { key: "reach", label: c.stSecReach },
            ]} />

            {/* 基本信息：门店是谁、在哪、怎么营业。经营状态与收款放「经营状况」，订单单独一个页签 */}
            {panel === "summary" && <>
              <DrawerSection first title={c.stTabBasic}>
                <FieldGrid>
                  <Field className="mb-3" label={c.stColMerchant}>{current.merchantName}</Field>
                  <Field className="mb-3" label={c.stColChain}>{current.chain ? `${current.chain.name} · ${current.chain.ownership === "DIRECT" ? c.stChainDirect : c.stChainFranchise}` : c.stNoChain}</Field>
                  <Field className="mb-3" label={c.stFieldOpenHours}>{current.openHours}</Field>
                </FieldGrid>
                <Field label={c.stFieldAddress}>{current.address}</Field>
                {(current.offlineViolationNo || current.pausedAt) && (
                  <FieldGrid>
                    {current.offlineViolationNo && (
                      <Field className="mb-3" label={c.stFieldOfflineViolation}><IdCell value={current.offlineViolationNo} /></Field>
                    )}
                    {current.pausedAt && (
                      <Field className="mb-3" label={c.stFieldPausedAt}>{fmtTime(current.pausedAt)}</Field>
                    )}
                  </FieldGrid>
                )}
                {blockers.length > 0 && (
                  <Field label={c.stCloseBlocked}>
                    <ul className="text-destructive">
                      {blockers.map((b) => <li key={b.type}>{blockerText(c, b)}</li>)}
                    </ul>
                  </Field>
                )}
                <Field label={c.stFieldAnnouncement}>
                  {current.announcement || <span className="text-muted-foreground">{c.stAnnouncementEmpty}</span>}
                </Field>
                {/* 配送四个数摆在一起：单看任何一个都判断不了这家店的配送划不划得来 */}
                <FieldGrid>
                  <Field className="mb-3" label={c.stFieldRadius}>{fill(c.stMeters, { n: current.deliveryRadiusM })}</Field>
                  <Field className="mb-3" label={c.stFieldMinOrder}>{money(current.deliveryMinOrderMinor)}</Field>
                  <Field className="mb-3" label={c.stFieldFee}>{money(current.deliveryFeeMinor)}</Field>
                  <Field className="mb-3" label={c.stFieldFreeThreshold}>{money(current.deliveryFreeThresholdMinor)}</Field>
                </FieldGrid>
              </DrawerSection>
              {detailActions && (
                <DrawerSection title={c.stSecActions}>{detailActions(current)}</DrawerSection>
              )}
            </>}

            {panel === "stats" && <>
              <StoreBusiness
                c={c} storeNo={current.storeNo} stats={stats}
                status={<StoreStateBadge c={c} map={statusMap} store={current} />}
                mode={current.businessMode === "SELF_OPERATED" ? c.stModeSelf : c.stModeThird}
                payMerchant={current.payMerchantNo ?? <span className="text-muted-foreground">{c.stPayFallback}</span>}
              />
              {storeStateOf(current).offline && !canBan && (
                <ReadOnlyNotice what={c.stReadOnlyWhat} perm="merchant:merchant:ban" className="mt-4" />
              )}
            </>}

            {panel === "orders" && <StoreOrders key={current.storeNo} c={c} storeNo={current.storeNo} />}

            {panel === "review" && (
              <div className="mt-4">
                <OperationalReview key={current.storeNo} storeNo={current.storeNo} onChanged={(r) => setCurrent((store) => store?.storeNo === r.storeNo ? { ...store, status: r.status, state: store.state ? { ...store.state, lifecycle: r.status as NonNullable<StoreGovern["state"]>["lifecycle"] } : store.state } : store)} />
              </div>
            )}

            {panel === "reach" && (
              <DrawerSection first title={c.stSecReach}>
              <FieldGrid>
                {/*
                  ⚠️ 这一栏此前读的是 mch_entity_community，而那张表线上是 **0 行**
                  （经营范围早就搬到 mch_service_area 了）—— 于是它对平台上
                  **每一家商家**都显示「未覆盖任何社区」。不是报错、不是空白，
                  是一行确定的「没有」：运营据此判断「这家还没配范围」，
                  而他配了，只是配在另一张表里。

                  现在三块分开：框了什么 / 排除了什么 / 实际覆盖到哪儿。
                */}
                <Field className="mb-3" label={c.stFieldCommunities}>
                  {detail.data?.coverage?.includes?.length
                    ? detail.data.coverage!.includes.map((a) => a.name).join("、")
                    : <span className="text-muted-foreground">{c.stNoCommunity}</span>}
                </Field>
                {/*
                  排除项**单列一栏**。混进上面那一栏，运营会读成「他做这儿」，
                  而事实正好相反 —— 一个字段读反比没有这个字段更糟。
                  没有排除项时整栏不出现：留一个空栏会让人以为「这里还没查出来」。
                */}
                {!!detail.data?.coverage?.excludes?.length && (
                  <Field className="mb-3" label={c.stFieldExcludes}>
                    <span className="text-destructive">
                      {detail.data.coverage!.excludes.map((a) => a.name).join("、")}
                    </span>
                  </Field>
                )}
                {/*
                  ⚠️ 每一处都 `coverage?.`：接**还没发这个字段的后端**时（部署有先后），
                  少一栏是「少一栏」，而 `coverage.includes` 直接抛 TypeError ——
                  整个抽屉白屏，运营连门店档案都打不开了。浏览器上当场撞到这个。

                  投影结果：**框了什么 ≠ 覆盖到什么**。框一个街道可能展开成 30 个聚落，
                  也可能一个都没有（那条街道下还没开通任何聚落）—— 后者在只看
                  「他框了什么」的界面上完全看不出来，而买家看到的是后者。
                */}
                <Field className="mb-3" label={c.stFieldReachable}>
                  {detail.data?.coverage ? (
                    detail.data.coverage.reachableCount === 0 ? (
                      <span className="text-destructive">{c.stReachableZero}</span>
                    ) : (
                      <>
                        <span className="tabular-nums">{fill(c.stReachableCount, { n: detail.data.coverage.reachableCount })}</span>
                        {!!detail.data.coverage.reachableSample.length && (
                          <span className="ml-2 txt-caption text-muted-foreground">
                            {detail.data.coverage.reachableSample.join("、")}
                            {detail.data.coverage.reachableCount > detail.data.coverage.reachableSample.length ? " …" : ""}
                          </span>
                        )}
                      </>
                    )
                  ) : "—"}
                </Field>
                <Field className="mb-3" label={c.stFieldPickups}>
                  {/* 空 = 没挂，不是没查到 —— 两者在界面上要分得开 */}
                  {detail.data?.pickupNames.length
                    ? detail.data.pickupNames.join("、")
                    : <span className="text-muted-foreground">{c.stNoPickup}</span>}
                </Field>
                <Field className="mb-3" label={c.stFieldScan30d}>
                  {detail.data ? detail.data.scanCount30d : "—"}
                </Field>
                <Field className="mb-3" label={c.stFieldRating}>
                  {/*
                    ★ 按**条数**判空，不按分值：ratingCount=0 是「暂无评价」，
                    按分值判会把「没人评过」显示成「0 分」。rating 是 ×10 的整数。
                  */}
                  {current.ratingCount
                    ? `${((current.rating ?? 0) / 10).toFixed(1)}（${current.ratingCount}）`
                    : <span className="text-muted-foreground">{c.stNoRating}</span>}
                </Field>
              </FieldGrid>
              </DrawerSection>
            )}
          </div>
        )}
      </Drawer>
      {dialog}
    </>
  );
}

/**
 * 经营状况页签：营业状态 + 今日 / 本月经营数 + 待处理积压。
 * 待处理四项摆在一起，运营看的是「这家店是不是没人管了」。
 */
function StoreBusiness({ c, storeNo, stats, status, mode, payMerchant }: {
  c: Copy;
  storeNo: string;
  stats: { data?: StoreStats; isLoading: boolean; error: unknown; refetch: () => unknown };
  status: ReactNode;
  mode: ReactNode;
  payMerchant: ReactNode;
}) {
  return (
    <>
      <DrawerSection first title={c.stSecStats}>
        <FieldGrid>
          <Field className="mb-3" label={c.stColStatus}>{status}</Field>
          <Field className="mb-3" label={c.stColMode}>{mode}</Field>
          <Field className="mb-3" label={c.stColPayMerchant}>{payMerchant}</Field>
        </FieldGrid>
        {stats.isLoading && <Skeleton className="h-24 w-full" />}
        {stats.error ? <ErrorState error={stats.error} onRetry={() => void stats.refetch()} /> : null}
        {stats.data && (
          <FieldGrid>
            <Field className="mb-3" label={c.stStatTodayOrders}>{stats.data.todayOrders}</Field>
            <Field className="mb-3" label={c.stStatTodayGmv}>{money(stats.data.todayGmvMinor)}</Field>
            <Field className="mb-3" label={c.stStatMonthOrders}>{stats.data.monthOrders}</Field>
            <Field className="mb-3" label={c.stStatMonthGmv}>{money(stats.data.monthGmvMinor)}</Field>
            {/* 自带客流占比直接对应这家店少付的佣金（ADR-004），所以与经营数摆在一起 */}
            <Field className="mb-3" label={c.stStatOwnedTraffic}>{Math.round(stats.data.ownedTrafficRate * 100)}%</Field>
          </FieldGrid>
        )}
      </DrawerSection>
      {stats.data && (
        <DrawerSection title={c.stBizTodo}>
          <FieldGrid>
            <Field className="mb-3" label={c.stStatToShip}>{stats.data.toShip}</Field>
            <Field className="mb-3" label={c.stStatToDeliver}>{stats.data.toDeliver}</Field>
            <Field className="mb-3" label={c.stStatToStock}>{stats.data.toStock}</Field>
            <Field className="mb-3" label={c.stStatToAfterSale}>{stats.data.toAfterSale}</Field>
          </FieldGrid>
          {/* 门店商品投影（P-11.2.1e）：缺货待补要能直接点过去看是哪几件 */}
          <Button size="sm" variant="outline" asChild>
            <Link href={`/products?tab=skus&storeNo=${encodeURIComponent(storeNo)}`} data-audit-skip="button-aschild">
              {c.stViewGoods}
            </Link>
          </Button>
        </DrawerSection>
      )}
    </>
  );
}

/**
 * 订单页签：这家店的订单，分页 + 按状态筛。
 * 后端与 OrderQ 早就支持 storeNo（P-11.2.1f）。不点开订单详情 —— 那会在门店抽屉上再叠一层；
 * 要处理某一单，用「看这家店的订单」去订单管理，那里带着门店筛选。
 */
function StoreOrders({ c, storeNo }: { c: Copy; storeNo: string }) {
  const orderStatusMap = useOrderStatusMap();
  const [status, setStatus] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const q = { storeNo, status: status || undefined, page, size };
  const orders = useQuery({ queryKey: ["orders", q], queryFn: () => api.listOrders(q) });

  const columns: Column<Order>[] = [
    { header: c.stOrderColNo, cell: (o) => <IdCell value={o.orderNo} />, numeric: true, align: "start" },
    { header: c.stOrderColAt, cell: (o) => fmtTime(o.createdAt) },
    { header: c.stOrderColBuyer, cell: (o) => o.buyerNickname },
    { header: c.stOrderColPay, cell: (o) => money(o.payAmount), numeric: true },
    { header: c.stOrderColStatus, cell: (o) => <OrderStatusBadge value={o.status} /> },
  ];

  return (
    <div className="mt-4">
      <div className="mb-3 flex flex-wrap items-center gap-2">
        <FilterSelect
          aria-label={c.stOrderColStatus}
          value={status}
          onChange={(v) => { setStatus(v); setPage(1); }}
          allLabel={c.stOrdersAllStatus}
          options={orderStatusMap}
        />
        <Button size="sm" variant="outline" className="ms-auto" asChild>
          <Link href={`/orders?storeNo=${encodeURIComponent(storeNo)}`} data-audit-skip="button-aschild">
            {c.stViewOrders}
          </Link>
        </Button>
      </div>
      <PagedTable
        query={orders}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        columns={columns}
        rowKey={(o) => o.orderNo}
        empty={c.stOrdersEmpty}
        compact
      />
    </div>
  );
}
