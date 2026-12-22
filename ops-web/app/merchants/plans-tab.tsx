"use client";

// 主体套餐：增值包与门店额度（矩阵 P-11.2.2~11.2.6）。核心表 mch_entity_plan。
//
// 这一页回答三个问题，每个都对应一个动作：
//   · 谁快掉下去了 → 去催（EXPIRING_7D）
//   · 谁已经掉进宽限期 → 去救（GRACE，**能力全保留**，还来得及）
//   · 谁已经降级 → 去回访（DOWNGRADED，顺便看降级后掉了多少单，那是定价的依据）
//
// 一期**没有在线支付**：商家点「升级」→ 联系平台 → 运营在这里授予。
// 线下购买单独核款；原手工授予仍用于赠送和协议处理。
//
// 详情只读。授予、额度各一个弹窗；购买核款、代购、销售报价各一个抽屉，都从操作列进 ——
// 此前这些全摊在同一个详情抽屉里，看一眼订阅现状要滑过三张资金表单。
import { useCallback, useState } from "react";
import Link from "next/link";
import { FinancialLockContext } from "@/components/offline/financial-lock";
import { PURCHASE_WORKSPACE_COPY } from "@/app/mall/purchase-workspace-copy";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useCopy } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import { usePaging } from "@/lib/use-paging";
import type { MerchantPlanRow, PlanStatus } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { FilterSelect } from "@/components/ui/filter-select";
import { RowActions } from "@/components/ui/dropdown-menu";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { PagedTable } from "@/components/ui/paged-table";
import type { MerchantsCopy as Copy } from "./copy";
import { PlanGrantDialog, PlanQuotaDialog } from "./plan-dialogs";
import { EntityAssistedPurchaseDrawer, EntityPurchasesDrawer } from "./plan-purchases";
import { PlanOffersDrawer } from "./plan-offers";
import { PLAN_PURCHASES_COPY, ASSISTED_PURCHASE_COPY } from "./plan-purchases-copy";

/**
 * 三档状态**不能压成「有效 / 无效」两档**：GRACE 的商家能力全在，
 * 而运营对他要做的事（打电话）与对 EXPIRED 的（回访、谈重新订阅）完全不同。
 */
const useStatusMap = (c: Copy): StatusMap<PlanStatus> => ({
  ACTIVE: { label: c.plStatusActive, tone: "success" },
  GRACE: { label: c.plStatusGrace, tone: "warning" },
  EXPIRED: { label: c.plStatusExpired, tone: "danger" },
});

const FILTER_OPTIONS = (c: Copy) => [
  { value: "EXPIRING_7D", label: c.plFilterExpiring },
  { value: "GRACE", label: c.plFilterGrace },
  { value: "DOWNGRADED", label: c.plFilterDowngraded },
];

/** 到期日按天显示：这张表上的决策粒度是「今天要不要打电话」，不是几点几分。 */
const day = (ms?: number | null) => (ms == null ? null : new Date(ms).toLocaleDateString());

/** 同一时刻只开一个抽屉；授予 / 额度弹窗可以叠在详情上 */
type DrawerMode = "view" | "purchases" | "assist" | "offers" | "signals";

export function PlansTab({ c }: { c: Copy }) {
  const workspace = useCopy(PURCHASE_WORKSPACE_COPY);
  const purchases = useCopy(PLAN_PURCHASES_COPY);
  const assisted = useCopy(ASSISTED_PURCHASE_COPY);
  const qc = useQueryClient();
  const allow = useCan();
  const statusMap = useStatusMap(c);

  const [keyword, setKeyword] = useState("");
  const [filter, setFilter] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [drawer, setDrawer] = useState<DrawerMode | null>(null);
  const [current, setCurrent] = useState<MerchantPlanRow | null>(null);
  const [dialog, setDialog] = useState<"grant" | "quota" | null>(null);
  const [financialLocks,setFinancialLocks]=useState<ReadonlySet<string>>(()=>new Set());
  const lockFinancial=useCallback((id:string,locked:boolean)=>setFinancialLocks(prev=>{
    if(prev.has(id)===locked)return prev;const next=new Set(prev);if(locked)next.add(id);else next.delete(id);return next;
  }),[]);

  // 授予与额度覆盖同一个码（处置面）；改档位定义是另一个码 ——
  // BD 能给某家授予套餐，但不能改「套餐是什么」
  const canGrant = allow("merchant:merchant:ban");
  const canAssist = canGrant && allow("commerce:mall:assisted:purchase");
  const canEditOffer = allow("system:param:update");

  const open = (mode: DrawerMode, r: MerchantPlanRow) => { setCurrent(r); setDrawer(mode); };
  const ask = (which: "grant" | "quota", r: MerchantPlanRow) => { setCurrent(r); setDialog(which); };
  // 有未完成的资金命令时不许关（useFinancialLock 登记进来的）
  const close = () => { if (!financialLocks.size) setDrawer(null); };
  const onSaved = (r: MerchantPlanRow) => {
    setDialog(null);
    setCurrent(r);
    qc.invalidateQueries({ queryKey: ["merchant-plans"] });
    // 授予会恢复被降级压下的门店 —— 门店档案那张表跟着变
    qc.invalidateQueries({ queryKey: ["stores-govern"] });
    // 在用数变了，档位定义那一页的 subscriberCount 也要重取
    qc.invalidateQueries({ queryKey: ["plan-defs"] });
  };

  const q = { keyword, filter, page, size };
  const list = useQuery({ queryKey: ["merchant-plans", q], queryFn: () => api.merchantPlans(q) });
  const defs = useQuery({ queryKey: ["plan-defs"], queryFn: () => api.planDefs(), enabled: dialog === "grant" });
  const signals = useQuery({ queryKey: ["plan-upgrade-signals"], queryFn: () => api.planUpgradeSignals(), enabled: drawer === "signals" });

  const columns: Column<MerchantPlanRow>[] = [
    { header: c.plColMerchant, cell: (r) => `${r.merchantName}（${r.merchantNo}）` },
    {
      header: c.plColPlan,
      cell: (r) => (
        <span className="flex items-center gap-2">
          {r.planCode}
          {/* 额度来源要显示得出来 —— 否则「这家怎么是 5 家？」只能靠翻审计日志回答 */}
          {r.quotaSource === "OVERRIDE" && <Badge tone="warning">{c.plSourceOverride}</Badge>}
          {r.quotaSource === "CONFIG" && <Badge tone="muted">{c.plSourceConfig}</Badge>}
        </span>
      ),
    },
    {
      header: c.plColQuota,
      // 用满了要看得见：它同时是「他为什么打电话来」和「该不该推升档」的答案
      cell: (r) => (
        <span className="flex items-center gap-2">
          {r.storeUsed}/{r.storeQuota}
          {r.storeUsed >= r.storeQuota && <Badge tone="warning">{c.plQuotaFull}</Badge>}
        </span>
      ),
      numeric: true, align: "start",
    },
    { header: c.plColStaff, cell: (r) => `${r.staffUsed}/${r.staffQuota}`, numeric: true, align: "start" },
    { header: c.plColStatus, cell: (r) => <StatusBadge map={statusMap} value={r.status} /> },
    {
      header: c.plColExpire,
      cell: (r) => day(r.expireAt) ?? <span className="text-muted-foreground">{c.plExpireNone}</span>,
    },
    {
      header: c.plColActions,
      cell: (r) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => open("view", r)}>{c.plDetail}</Button>
          {canGrant && <Button size="sm" variant="ghost" onClick={() => ask("grant", r)}>{c.plBtnGrant}</Button>}
          <RowActions actions={[
            canGrant && { label: c.plSecQuota, onSelect: () => ask("quota", r) },
            { label: purchases.title, onSelect: () => open("purchases", r) },
            canAssist && { label: assisted.title, onSelect: () => open("assist", r) },
            canEditOffer && { label: purchases.offers, onSelect: () => open("offers", r) },
          ]} />
        </div>
      ),
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.plSearchPh}>
        <FilterSelect
          aria-label={c.plColStatus} value={filter} allLabel={c.plFilterAll}
          options={FILTER_OPTIONS(c)} onChange={(v) => { setFilter(v); setPage(1); }}
        />
        <div className="ms-auto flex gap-2">
          <Button size="sm" variant="outline" onClick={() => { setCurrent(null); setDrawer("signals"); }}>{c.plSecSignals}</Button>
          {/* 跨主体按编号查购买单在商城「购买订单」办；这里只管这张表上这一家的 */}
          {allow("commerce:mall:order:read") && (
            <Button size="sm" variant="outline" asChild>
              <Link href="/mall?tab=orders&kind=ENTITY" data-audit-skip="button-aschild">{workspace.title}</Link>
            </Button>
          )}
        </div>
      </Toolbar>

      <PagedTable
        query={list}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={list.isLoading}
        columns={columns}
        rowKey={(r) => r.merchantNo}
        empty={c.plEmpty}
      />

      <PlanDetailDrawer
        c={c} open={drawer === "view"} row={current} canGrant={canGrant} onClose={close}
        onGrant={() => setDialog("grant")} onQuota={() => setDialog("quota")}
      />
      <Drawer open={drawer === "signals"} onOpenChange={(o) => !o && close()} title={c.plSecSignals} width="w-[720px]">
        <UpgradeSignals c={c} rows={signals.data} loading={signals.isLoading}
                        error={signals.error} onRetry={() => signals.refetch()} />
      </Drawer>
      <FinancialLockContext.Provider value={lockFinancial}>
        {current && drawer === "purchases" && <EntityPurchasesDrawer key={current.merchantNo} entityNo={current.merchantNo} entityName={current.merchantName} onClose={close} locked={financialLocks.size > 0} />}
        {current && drawer === "assist" && <EntityAssistedPurchaseDrawer key={current.merchantNo} entityNo={current.merchantNo} entityName={current.merchantName} onClose={close} onDone={() => setDrawer("purchases")} />}
        {current && drawer === "offers" && <PlanOffersDrawer key={current.merchantNo} entityNo={current.merchantNo} entityName={current.merchantName} onClose={close} />}
      </FinancialLockContext.Provider>

      {current && dialog === "grant" && (
        <PlanGrantDialog c={c} row={current} defs={defs.data ?? []} onClose={() => setDialog(null)} onSaved={onSaved} />
      )}
      {current && dialog === "quota" && (
        <PlanQuotaDialog c={c} row={current} onClose={() => setDialog(null)} onSaved={onSaved} />
      )}
    </>
  );
}

/** 订阅现状：只读。底栏两个按钮各打开一个弹窗 */
function PlanDetailDrawer({ c, open, row, canGrant, onClose, onGrant, onQuota }: {
  c: Copy;
  open: boolean;
  row: MerchantPlanRow | null;
  canGrant: boolean;
  onClose: () => void;
  onGrant: () => void;
  onQuota: () => void;
}) {
  const statusMap = useStatusMap(c);
  return (
    <Drawer
      open={open && !!row}
      onOpenChange={(o) => !o && onClose()}
      title={row?.merchantName ?? ""}
      desc={row?.merchantNo}
      width="w-[560px]"
      footer={canGrant ? (
        <>
          <Button variant="outline" onClick={onQuota}>{c.plSecQuota}</Button>
          <Button onClick={onGrant}>{c.plSecGrant}</Button>
        </>
      ) : null}
    >
      {row && (
        <>
          <DrawerSection first title={c.plSecPlan}>
            <FieldGrid>
              <Field className="mb-3" label={c.plColPlan}>{row.planCode}</Field>
              <Field className="mb-3" label={c.plColStatus}><StatusBadge map={statusMap} value={row.status} /></Field>
              <Field className="mb-3" label={c.plColQuota}>{row.storeUsed}/{row.storeQuota}</Field>
              <Field className="mb-3" label={c.plColStaff}>{row.staffUsed}/{row.staffQuota}</Field>
              <Field className="mb-3" label={c.plColExpire}>{day(row.expireAt) ?? c.plExpireNone}</Field>
              <Field className="mb-3" label={c.plFieldGrantedBy}>{row.grantedBy ?? "-"}</Field>
              <Field className="mb-3" label={c.plFieldQuotaSource}>
                {row.quotaSource === "OVERRIDE" ? c.plSourceOverride
                  : row.quotaSource === "CONFIG" ? c.plSourceConfig : c.plSourcePlan}
              </Field>
              <Field className="mb-3" label={c.plFieldTrialUsed}>{row.trialUsed ? "✓" : "-"}</Field>
            </FieldGrid>
            {/* 降级时间非空 = 已经压过店了。它是「这家为什么只剩一家店在营业」的答案 */}
            {row.downgradedAt != null && (
              <Field label={c.plDowngradedAt}>{day(row.downgradedAt)}</Field>
            )}
          </DrawerSection>
          {!canGrant && <ReadOnlyNotice what={c.plReadOnlyGrant} perm="merchant:merchant:ban" />}
        </>
      )}
    </Drawer>
  );
}

/** 升档信号：一个人名下多个主体 —— 他已经在多店经营，只是绕过了额度。 */
function UpgradeSignals({ c, rows, loading, error, onRetry }: {
  c: Copy; rows?: { ownerUserNo: string; entityNos: string[]; entityNames: string[]; entityCount: number }[]; loading: boolean;
  error?: unknown; onRetry?: () => void;
}) {
  const columns: Column<NonNullable<typeof rows>[number]>[] = [
    { header: c.plSignalOwner, cell: (r) => r.ownerUserNo },
    { header: c.plSignalEntities, cell: (r) => r.entityNames.join("、") },
    { header: c.plDefColSubs, cell: (r) => r.entityCount, numeric: true, align: "start" },
  ];
  return (
    <DataTable columns={columns} rows={rows} loading={loading} error={error} onRetry={onRetry}
               rowKey={(r) => r.ownerUserNo} empty={c.plSignalsEmpty} />
  );
}
