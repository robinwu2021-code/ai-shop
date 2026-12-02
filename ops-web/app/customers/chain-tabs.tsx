"use client";
// 连锁与品牌（n_base 四域 WP7，09 §7）：只读。连锁的建立、换主体、成员进出都是商家集团自己的事。
// 直营 / 加盟、是否清分由后端按 StoreChainPort 的同一口径给出，这里只展示，不另判。
import { useState } from "react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useReportingIdentity } from "@/lib/use-reporting-identity";
import { useCan } from "@/lib/use-can";
import { usePaging } from "@/lib/use-paging";
import { useCopy } from "@/lib/use-copy";
import { fmtTime } from "@/lib/utils";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { FilterSelect, TextFilter } from "@/components/ui/filter-select";
import { HelpNote } from "@/components/ui/help-note";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { ChainDesignation, OpsBrand, OpsChain, OpsChainMember } from "@/lib/api/contracts/customer";
import { CUSTOMERS_COPY, type CustomersCopy } from "./copy";

function statusText(c: CustomersCopy, s: string) { return s === "ACTIVE" ? c.statusActive : s === "INACTIVE" ? c.statusInactive : s; }
function pagingProps(p: ReturnType<typeof usePaging>) { return { page: p.page, size: p.size, onPage: p.setPage, onSize: p.setSize }; }

function DesignationFields({ c, d }: { c: CustomersCopy; d: ChainDesignation | null }) {
  if (!d) return <p className="text-muted-foreground">{c.missing}</p>;
  return <FieldGrid>
    <Field label={c.chainEntity}>{d.entityName ?? d.entityNo}<br /><small>{d.entityNo}</small></Field>
    <Field label={c.designationVersion}>{d.versionIndex}</Field>
    <Field label={c.effectiveAt}>{d.effectiveAt ? fmtTime(d.effectiveAt) : c.missing}</Field>
  </FieldGrid>;
}

export function ChainsTab() {
  const identity = useReportingIdentity();
  const c = useCopy(CUSTOMERS_COPY), can = useCan(), sp = useSearchParams(), paging = usePaging();
  const [keyword, setKeyword] = useState("");
  const [managementNo, setManagementNo] = useState(sp.get("managementNo") ?? "");
  // 品牌页「查看连锁」带品牌号过来：只当初值，之后跟着输入框走
  const [brandNo, setBrandNo] = useState(sp.get("brandNo") ?? "");
  const [status, setStatus] = useState("");
  const [selected, setSelected] = useState<OpsChain | null>(null);
  const filter = { keyword: keyword || undefined, managementNo: managementNo || undefined, brandNo: brandNo || undefined, status: status || undefined, page: paging.page, size: paging.size };
  const q = useQuery({ queryKey: [...identity, "ops-chains", filter], queryFn: () => api.opsChains(filter) });
  const detail = useQuery({ queryKey: [...identity, "ops-chain", selected?.chainNo], queryFn: () => api.opsChain(selected!.chainNo), enabled: !!selected });
  const members = useQuery({ queryKey: [...identity, "ops-chain-stores", selected?.chainNo], queryFn: () => api.opsChainStores(selected!.chainNo), enabled: !!selected });
  const reset = () => paging.setPage(1);
  const cols: Column<OpsChain>[] = [
    { header: c.chain, cell: r => <span>{r.name}<br /><small>{r.chainNo}</small></span> },
    { header: c.management, cell: r => r.managementName ?? r.managementNo },
    { header: c.brand, cell: r => r.brand.name ?? r.brand.brandNo },
    { header: c.chainEntity, cell: r => r.chainEntity.name ?? r.chainEntity.entityNo },
    { header: c.status, cell: r => statusText(c, r.status) },
    { header: c.storedValue, cell: r => r.storedValueStatus === "NONE" ? c.storedValueNone : r.storedValueStatus },
    { header: c.storeCount, numeric: true, cell: r => r.storeCount },
    { header: c.detail, cell: r => <Button size="sm" variant="outline" onClick={() => setSelected(r)}>{c.detail}</Button> },
  ];
  const memberCols: Column<OpsChainMember>[] = [
    { header: c.storeName, cell: r => <span>{r.name}<br /><small>{r.storeNo}</small></span> },
    { header: c.entity, cell: r => r.entityName ?? r.entityNo },
    { header: c.ownership, cell: r => <Badge tone={r.ownership === "DIRECT" ? "success" : "info"}>{r.ownership === "DIRECT" ? c.direct : c.franchise}</Badge> },
    { header: c.clearing, cell: r => r.clearingRequired ? c.yes : c.no },
    { header: c.storeState, cell: r => r.state.acceptingOrders ? <Badge tone="success">{c.accepting}</Badge> : <Badge tone="muted">{c.notAccepting}</Badge> },
    { header: c.chainJoinedAt, cell: r => r.joinedAt ? fmtTime(r.joinedAt) : c.missing },
  ];
  const d = detail.data;
  return <><HelpNote>{c.chainHint}</HelpNote>
    <Toolbar search={keyword} onSearch={v => { setKeyword(v); reset(); }} searchPlaceholder={c.searchChains}>
      <TextFilter value={managementNo} onChange={v => { setManagementNo(v); reset(); }} placeholder={c.managementFilter} aria-label={c.managementFilter} />
      <TextFilter value={brandNo} onChange={v => { setBrandNo(v); reset(); }} placeholder={c.chainBrandFilter} aria-label={c.chainBrandFilter} />
      <FilterSelect aria-label={c.status} value={status} allLabel={c.statusAll} options={[{ value: "ACTIVE", label: c.statusActive }, { value: "INACTIVE", label: c.statusInactive }]} onChange={v => { setStatus(v); reset(); }} />
    </Toolbar>
    <PagedTable query={q} {...pagingProps(paging)} columns={cols} rowKey={r => r.chainNo} empty={c.empty} />
    <Drawer open={!!selected} onOpenChange={open => { if (!open) setSelected(null); }} title={selected?.name ?? c.chains} desc={selected?.chainNo} width="w-[720px]">
      {detail.error && <p role="alert">{String(detail.error)} <Button variant="outline" onClick={() => detail.refetch()}>{c.retry}</Button></p>}
      {d && <>
        <DrawerSection first title={c.chain}><FieldGrid>
          <Field label={c.management}>{d.managementName ?? d.managementNo}</Field>
          <Field label={c.brand}>{d.brand.name ?? d.brand.brandNo}</Field>
          <Field label={c.status}>{statusText(c, d.status)}</Field>
          <Field label={c.storedValue}>{d.storedValueStatus === "NONE" ? c.storedValueNone : d.storedValueStatus}</Field>
        </FieldGrid></DrawerSection>
        <DrawerSection title={c.settlement}><DesignationFields c={c} d={d.settlement} /></DrawerSection>
        {d.pendingSettlement && <DrawerSection title={c.pendingSettlement}><DesignationFields c={c} d={d.pendingSettlement} /></DrawerSection>}
      </>}
      <DrawerSection title={c.chainMembers}>
        {selected && can("merchant:merchant:read") && <p className="mb-2"><Link className="focus-ring underline" href={`/customers?tab=stores&chainNo=${encodeURIComponent(selected.chainNo)}`}>{c.viewStores}</Link></p>}
        <DataTable columns={memberCols} rows={members.data} loading={members.isLoading} error={members.error} onRetry={() => members.refetch()} rowKey={r => r.storeNo} empty={c.empty} />
      </DrawerSection>
    </Drawer>
  </>;
}

export function BrandsTab() {
  const identity = useReportingIdentity();
  const c = useCopy(CUSTOMERS_COPY), paging = usePaging();
  const [keyword, setKeyword] = useState("");
  const [managementNo, setManagementNo] = useState("");
  const filter = { keyword: keyword || undefined, managementNo: managementNo || undefined, page: paging.page, size: paging.size };
  const q = useQuery({ queryKey: [...identity, "ops-brands", filter], queryFn: () => api.opsBrands(filter) });
  const cols: Column<OpsBrand>[] = [
    { header: c.brand, cell: r => <span>{r.name}<br /><small>{r.brandNo}</small></span> },
    { header: c.management, cell: r => r.managementName ?? r.managementNo },
    { header: c.trademarkHolder, cell: r => r.trademarkHolderEntityNo ?? c.missing },
    { header: c.status, cell: r => statusText(c, r.status) },
    { header: c.chainCount, numeric: true, cell: r => r.chainCount },
    { header: c.detail, cell: r => r.chainCount > 0 ? <Link className="focus-ring underline" href={`/customers?tab=chains&brandNo=${encodeURIComponent(r.brandNo)}`}>{c.viewChains}</Link> : c.missing },
  ];
  return <><HelpNote>{c.brandHint}</HelpNote>
    <Toolbar search={keyword} onSearch={v => { setKeyword(v); paging.setPage(1); }} searchPlaceholder={c.searchBrands}>
      <TextFilter value={managementNo} onChange={v => { setManagementNo(v); paging.setPage(1); }} placeholder={c.managementFilter} aria-label={c.managementFilter} />
    </Toolbar>
    <PagedTable query={q} {...pagingProps(paging)} columns={cols} rowKey={r => r.brandNo} empty={c.empty} />
  </>;
}
