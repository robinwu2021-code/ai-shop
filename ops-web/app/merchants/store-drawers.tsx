"use client";

// 门店的五个抽屉，各答一个问题：档案（是谁、在哪、怎么配送）、经营状况、订单、经营审核、覆盖与取货。
// 都从门店档案的操作列打开，打开哪个才取哪个的数。停业 / 关店这类写动作不在这里，在操作列「更多」。
import { useState, type ReactNode } from "react";
import Link from "next/link";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill, useCopy } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import { usePaging } from "@/lib/use-paging";
import { fmtTime, money, orderMoney } from "@/lib/utils";
import type { Order, StoreGovern } from "@/lib/types";
import { storeStateLabel, storeStateOf, type StoreStateLabel } from "@ai-shop/core/store-state";
import type { StoreCloseBlocker } from "@/lib/store-state";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { OrderStatusBadge, useOrderStatusMap } from "@/components/status";
import { Button } from "@/components/ui/button";
import type { Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { FilterSelect } from "@/components/ui/filter-select";
import { ErrorState, IdCell, Skeleton } from "@/components/ui/misc";
import { PagedTable } from "@/components/ui/paged-table";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import type { MerchantsCopy as Copy } from "./copy";
import { OperationalReview } from "./operational-review";
import { STORE_REVIEW_COPY } from "./operational-review-copy";

interface StoreDrawerProps { c: Copy; store: StoreGovern; onClose: () => void }

const storeDesc = (s: StoreGovern) => `${s.name} · ${s.storeNo} · ${s.merchantName}`;

/**
 * 门店状态三维（TDD-门店状态三维拆分）合成一个展示标签，**不能压成「营业 / 停业」两档**：
 * 商家停用是商家自己关的，强制下线与停业是平台压下的 —— 运营对这几种要做的事不同。
 * 优先级：已关店 → 已下线 → 商家停用 → 待开业 → 停业 → 套餐只读 → 营业中。
 */
const statusMapOf = (c: Copy, pending: string): StatusMap<StoreStateLabel> => ({
  OPEN: { label: c.stStatusActive, tone: "success" },
  PENDING_OPEN: { label: pending, tone: "warning" },
  PAUSED: { label: c.stStatusPaused, tone: "warning" },
  PLAN_SUSPENDED: { label: c.stStatusPlan, tone: "muted" },
  DISABLED: { label: c.stStatusDisabled, tone: "muted" },
  OFFLINE: { label: c.stStatusSuspended, tone: "danger" },
  CLOSED: { label: c.stStatusClosed, tone: "muted" },
});

/** 列表与详情里的状态徽标：停业带上原因（运营暂停 / 主体冻结） */
export function StoreStateBadge({ c, store }: { c: Copy; store: StoreGovern }) {
  const map = statusMapOf(c, useCopy(STORE_REVIEW_COPY).pending);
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

/** 档案：只读。`actions` 是宿主页塞进来的跳转链接（会员管理那边的代购 / 会员入口） */
export function StoreDetailDrawer({ c, store, actions, onClose }: StoreDrawerProps & { actions?: ReactNode }) {
  const canBan = useCan()("merchant:merchant:ban");
  return (
    <Drawer open onOpenChange={(o) => !o && onClose()} title={store.name} desc={`${store.storeNo} · ${store.merchantName}`} width="w-[560px]">
      <DrawerSection first title={c.stTabBasic}>
        <FieldGrid>
          <Field className="mb-3" label={c.stColMerchant}>{store.merchantName}</Field>
          <Field className="mb-3" label={c.stColChain}>{store.chain ? `${store.chain.name} · ${store.chain.ownership === "DIRECT" ? c.stChainDirect : c.stChainFranchise}` : c.stNoChain}</Field>
          <Field className="mb-3" label={c.stFieldOpenHours}>{store.openHours}</Field>
        </FieldGrid>
        <Field label={c.stFieldAddress}>{store.address}</Field>
        {(store.offlineViolationNo || store.pausedAt) && (
          <FieldGrid>
            {store.offlineViolationNo && (
              <Field className="mb-3" label={c.stFieldOfflineViolation}><IdCell value={store.offlineViolationNo} /></Field>
            )}
            {store.pausedAt && (
              <Field className="mb-3" label={c.stFieldPausedAt}>{fmtTime(store.pausedAt)}</Field>
            )}
          </FieldGrid>
        )}
        <Field label={c.stFieldAnnouncement}>
          {store.announcement || <span className="text-muted-foreground">{c.stAnnouncementEmpty}</span>}
        </Field>
        {/* 配送四个数摆在一起：单看任何一个都判断不了这家店的配送划不划得来 */}
        <FieldGrid>
          <Field className="mb-3" label={c.stFieldRadius}>{fill(c.stMeters, { n: store.deliveryRadiusM })}</Field>
          <Field className="mb-3" label={c.stFieldMinOrder}>{money(store.deliveryMinOrderMinor)}</Field>
          <Field className="mb-3" label={c.stFieldFee}>{money(store.deliveryFeeMinor)}</Field>
          <Field className="mb-3" label={c.stFieldFreeThreshold}>{money(store.deliveryFreeThresholdMinor)}</Field>
        </FieldGrid>
      </DrawerSection>
      {actions && (
        <DrawerSection title={c.stSecActions}>{actions}</DrawerSection>
      )}
      {storeStateOf(store).offline && !canBan && (
        <ReadOnlyNotice what={c.stReadOnlyWhat} perm="merchant:merchant:ban" className="mt-4" />
      )}
    </Drawer>
  );
}

/** 关店前置检查没过：把卡住的几项列给人看。关店弹窗此时已收起，不会被挡住 */
export function StoreCloseBlockedDrawer({ c, store, blockers, onClose }: StoreDrawerProps & { blockers: StoreCloseBlocker[] }) {
  return (
    <Drawer open onOpenChange={(o) => !o && onClose()} title={c.stCloseBlocked} desc={storeDesc(store)}>
      <ul className="space-y-2 txt-body text-destructive" role="alert">
        {blockers.map((b) => <li key={b.type}>{blockerText(c, b)}</li>)}
      </ul>
      <Button size="sm" variant="outline" className="mt-4" asChild>
        <Link href={`/orders?storeNo=${encodeURIComponent(store.storeNo)}`} data-audit-skip="button-aschild">{c.stViewOrders}</Link>
      </Button>
    </Drawer>
  );
}

export function StoreReviewDrawer({ store, onClose }: Omit<StoreDrawerProps, "c">) {
  const review = useCopy(STORE_REVIEW_COPY);
  return (
    <Drawer open onOpenChange={(o) => !o && onClose()} title={review.title} desc={storeDesc(store)}>
      <OperationalReview storeNo={store.storeNo} />
    </Drawer>
  );
}

/** 覆盖社区 / 挂靠自提点 / 扫码数（P-11.2.1c） */
export function StoreReachDrawer({ c, store, onClose }: StoreDrawerProps) {
  const detail = useQuery({ queryKey: ["store-detail", store.storeNo], queryFn: () => api.getStore(store.storeNo) });
  return (
    <Drawer open onOpenChange={(o) => !o && onClose()} title={c.stSecReach} desc={storeDesc(store)} width="w-[560px]">
      {detail.isLoading && <Skeleton className="h-24 w-full" />}
      {/* 失败不能落到「未覆盖任何社区」上：那是一句确定的结论 */}
      {detail.error ? <ErrorState error={detail.error} onRetry={() => void detail.refetch()} /> : null}
      {detail.data && (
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
            {store.ratingCount
              ? `${((store.rating ?? 0) / 10).toFixed(1)}（${store.ratingCount}）`
              : <span className="text-muted-foreground">{c.stNoRating}</span>}
          </Field>
        </FieldGrid>
      )}
    </Drawer>
  );
}

/**
 * 经营状况：营业状态 + 今日 / 本月经营数 + 待处理积压。
 * 待处理四项摆在一起，运营看的是「这家店是不是没人管了」。
 */
export function StoreStatsDrawer({ c, store, onClose }: StoreDrawerProps) {
  const stats = useQuery({ queryKey: ["store-stats", store.storeNo], queryFn: () => api.getStoreStats(store.storeNo) });
  return (
    <Drawer open onOpenChange={(o) => !o && onClose()} title={c.stSecStats} desc={storeDesc(store)} width="w-[560px]">
      <DrawerSection first title={c.stSecStats}>
        <FieldGrid>
          <Field className="mb-3" label={c.stColStatus}><StoreStateBadge c={c} store={store} /></Field>
          <Field className="mb-3" label={c.stColMode}>{store.businessMode === "SELF_OPERATED" ? c.stModeSelf : c.stModeThird}</Field>
          <Field className="mb-3" label={c.stColPayMerchant}>{store.payMerchantNo ?? <span className="text-muted-foreground">{c.stPayFallback}</span>}</Field>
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
            <Link href={`/products?tab=skus&storeNo=${encodeURIComponent(store.storeNo)}`} data-audit-skip="button-aschild">
              {c.stViewGoods}
            </Link>
          </Button>
        </DrawerSection>
      )}
    </Drawer>
  );
}

/**
 * 订单：这家店的订单，分页 + 按状态筛。
 * 后端与 OrderQ 早就支持 storeNo（P-11.2.1f）。不点开订单详情 —— 那会在这个抽屉上再叠一层；
 * 要处理某一单，用「看这家店的订单」去订单管理，那里带着门店筛选。
 */
export function StoreOrdersDrawer({ c, store, onClose }: StoreDrawerProps) {
  const storeNo = store.storeNo;
  const orderStatusMap = useOrderStatusMap();
  const [status, setStatus] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const q = { storeNo, status: status || undefined, page, size };
  const orders = useQuery({ queryKey: ["orders", q], queryFn: () => api.listOrders(q) });

  const columns: Column<Order>[] = [
    { header: c.stOrderColNo, cell: (o) => <IdCell value={o.orderNo} />, numeric: true, align: "start" },
    { header: c.stOrderColAt, cell: (o) => fmtTime(o.createdAt) },
    { header: c.stOrderColBuyer, cell: (o) => o.buyerNickname },
    { header: c.stOrderColPay, cell: (o) => orderMoney(o.payAmount, o.currency), numeric: true },
    { header: c.stOrderColStatus, cell: (o) => <OrderStatusBadge value={o.status} /> },
  ];

  return (
    // 里面嵌一张分页表：按「列表与抽屉」规范取 720 档
    <Drawer open onOpenChange={(o) => !o && onClose()} title={c.stTabOrders} desc={storeDesc(store)} width="w-[720px]">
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
    </Drawer>
  );
}
