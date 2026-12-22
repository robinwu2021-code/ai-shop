"use client";
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useReportingIdentity } from "@/lib/use-reporting-identity";
import { useCan } from "@/lib/use-can";
import { usePaging } from "@/lib/use-paging";
import { useCopy } from "@/lib/use-copy";
import { fmtTime } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Drawer } from "@/components/ui/drawer";
import { HelpNote } from "@/components/ui/help-note";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { CustomerRegistration } from "@/lib/api/contracts/customer";
import { CUSTOMERS_COPY } from "./copy";
import { pagingProps, storeCols } from "./shared";

export function RegistrationsTab(){
  const identity=useReportingIdentity();
  const c=useCopy(CUSTOMERS_COPY),can=useCan(),paging=usePaging(),[keyword,setKeyword]=useState(""),[selected,setSelected]=useState<CustomerRegistration|null>(null);
  const q=useQuery({queryKey:[...identity,"customer-registrations",keyword,paging.page,paging.size],queryFn:()=>api.customerRegistrations({keyword:keyword||undefined,page:paging.page,size:paging.size})});
  const stores=useQuery({queryKey:[...identity,"customer-registration-stores",selected?.userNo],queryFn:()=>api.customerRegistrationStores(selected!.userNo),enabled:!!selected});
  const cols:Column<CustomerRegistration>[]=[{header:c.userNo,cell:r=>r.userNo},{header:c.nickname,cell:r=>r.nickname??c.missing},{header:c.status,cell:r=>r.status},{header:c.market,cell:r=>r.market??c.missing},{header:c.registeredAt,cell:r=>fmtTime(r.registeredAt)},{header:c.entities,numeric:true,cell:r=>r.entityCount},{header:c.storeCount,numeric:true,cell:r=>r.storeCount},{header:c.detail,cell:r=><Button size="sm" variant="outline" onClick={()=>setSelected(r)}>{c.detail}</Button>}];
  return <><HelpNote>{c.userHint}</HelpNote><Toolbar search={keyword} onSearch={v=>{setKeyword(v);paging.setPage(1);}} searchPlaceholder={c.searchUsers}/>
    <PagedTable query={{...q,data:q.data?.page}} {...pagingProps(paging)} columns={cols} rowKey={r=>r.userNo} empty={c.empty}/>
    <Drawer open={!!selected} onOpenChange={open=>{if(!open)setSelected(null);}} title={selected?.nickname??selected?.userNo??c.users} desc={selected?.userNo}><DataTable columns={storeCols(c,can("merchant:merchant:read"))} rows={stores.data} loading={stores.isLoading} error={stores.error} onRetry={()=>stores.refetch()} rowKey={r=>r.storeNo} empty={c.empty}/></Drawer>
  </>;
}
