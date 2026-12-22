"use client";
// 连锁与品牌（n_base 四域 WP7，09 §7）：只读。连锁的建立、换主体、成员进出都是商家集团自己的事。
// 直营 / 加盟、是否清分由后端按 StoreChainPort 的同一口径给出，这里只展示，不另判。
import { useState } from "react";
import Link from "next/link";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useReportingIdentity } from "@/lib/use-reporting-identity";
import { usePaging } from "@/lib/use-paging";
import { useCopy } from "@/lib/use-copy";
import { type Column } from "@/components/ui/data-table";
import { TextFilter } from "@/components/ui/filter-select";
import { HelpNote } from "@/components/ui/help-note";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { OpsBrand } from "@/lib/api/contracts/customer";
import { CUSTOMERS_COPY } from "./copy";
import { pagingProps, statusText } from "./shared";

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
