"use client";
import { useState } from "react";
import { useSearchParams } from "next/navigation";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useReportingIdentity } from "@/lib/use-reporting-identity";
import { useCan } from "@/lib/use-can";
import { usePaging } from "@/lib/use-paging";
import { useCopy } from "@/lib/use-copy";
import { fmtTime } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { TextFilter } from "@/components/ui/filter-select";
import { HelpNote } from "@/components/ui/help-note";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { PlatformMember, CustomerMembership, CustomerMemberSource } from "@/lib/api/contracts/customer";
import { CUSTOMERS_COPY, type CustomersCopy } from "./copy";
import { pagingProps, storeCols } from "./shared";

function sourceName(c:CustomersCopy,type:string|null){return type?(c as Record<string,string>)[`source_${type}`]??type:c.missing;}
export function PlatformMembersTab(){
  const identity=useReportingIdentity();
  const c=useCopy(CUSTOMERS_COPY),can=useCan(),sp=useSearchParams(),paging=usePaging(),[keyword,setKeyword]=useState(""),[storeNo,setStoreNo]=useState(sp.get("storeNo")??""),[brandNo,setBrandNo]=useState(sp.get("brandNo")??""),[selected,setSelected]=useState<string|null>(null),[sub,setSub]=useState<"stores"|"history"|null>(null);
  const validKeyword=!keyword||/^(?:[0-9]{4}|[A-Za-z][A-Za-z0-9_-]{2,63})$/.test(keyword);
  const q=useQuery({queryKey:[...identity,"platform-members",keyword,storeNo,brandNo,paging.page,paging.size],queryFn:()=>api.platformMembers({keyword:keyword||undefined,storeNo:storeNo||undefined,brandNo:brandNo||undefined,page:paging.page,size:paging.size}),enabled:validKeyword});
  const detail=useQuery({queryKey:[...identity,"platform-member",selected],queryFn:()=>api.platformMember(selected!),enabled:!!selected});
  const cols:Column<PlatformMember>[]=[{header:c.memberNo,cell:r=><Button size="sm" variant="outline" onClick={()=>setSelected(r.personNo)}>{r.personNo}</Button>},{header:c.phone,cell:r=>r.phoneTail?`···${r.phoneTail}`:c.missing},{header:c.sourceStore,cell:r=>r.sourceStoreName??r.sourceStoreNo??c.unknownSource},{header:c.source,cell:r=>sourceName(c,r.sourceType)},{header:c.joinedAt,cell:r=>fmtTime(r.joinedAt)},{header:c.membershipCount,numeric:true,cell:r=>r.membershipCount},{header:c.status,cell:r=>r.status}];
  const membershipCols:Column<CustomerMembership>[]=[{header:c.relation,cell:r=>r.memberNo},{header:c.entity,cell:r=>r.entityName??r.entityNo},{header:c.sourceStore,cell:r=>r.sourceStoreName??r.sourceStoreNo??c.unknownSource},{header:c.joinedAt,cell:r=>fmtTime(r.joinedAt)},{header:c.status,cell:r=>r.status}];
  const historyCols:Column<CustomerMemberSource>[]=[{header:c.relation,cell:r=>r.memberNo},{header:c.sourceType,cell:r=>sourceName(c,r.sourceType)},{header:c.sourceStore,cell:r=>r.storeName??r.storeNo??c.unknownSource},{header:c.sourceTime,cell:r=>fmtTime(r.occurredAt)},{header:c.firstSource,cell:r=>r.first?c.yes:c.no}];
  return <><HelpNote>{c.memberHint}</HelpNote><Toolbar search={keyword} onSearch={v=>{setKeyword(v.trim());paging.setPage(1);}} searchPlaceholder={c.searchMembers}><TextFilter value={storeNo} onChange={v=>{setStoreNo(v);paging.setPage(1);}} placeholder={c.storeFilter} aria-label={c.storeFilter}/><TextFilter value={brandNo} onChange={v=>{setBrandNo(v);paging.setPage(1);}} placeholder={c.brandFilter} aria-label={c.brandFilter}/></Toolbar>
    {!validKeyword?<p role="status">{c.searchMembers}</p>:<PagedTable query={q} {...pagingProps(paging)} columns={cols} rowKey={r=>r.personNo} empty={c.empty}/>}
    <Drawer open={!!selected} onOpenChange={open=>{if(!open){setSelected(null);setSub(null);}}} title={selected??c.members}>
      {detail.error&&<p role="alert">{String(detail.error)} <Button variant="outline" onClick={()=>detail.refetch()}>{c.retry}</Button></p>}
      {detail.data&&<><FieldGrid><Field label={c.userNo}>{detail.data.person.userNo??c.noAccount}</Field><Field label={c.sourceStore}>{detail.data.person.sourceStoreName??detail.data.person.sourceStoreNo??c.unknownSource}</Field></FieldGrid>
        <div className="mb-3 flex flex-wrap gap-2"><Button size="sm" variant="outline" onClick={()=>setSub("stores")}>{c.linkedStores}</Button><Button size="sm" variant="outline" onClick={()=>setSub("history")}>{c.history}</Button></div>
        <DrawerSection title={c.relationships}><DataTable columns={membershipCols} rows={detail.data.memberships} error={detail.error} onRetry={()=>detail.refetch()} rowKey={r=>r.memberNo} empty={c.empty}/></DrawerSection></>}
    </Drawer>
    {/* 关联门店、入会来源各开一个二级抽屉：会员详情一屏只放身份与关联关系 */}
    <Drawer open={!!selected&&sub==="stores"} onOpenChange={open=>{if(!open)setSub(null);}} title={c.linkedStores} desc={selected??undefined}><DataTable columns={storeCols(c,can("merchant:merchant:read"))} rows={detail.data?.stores} loading={detail.isLoading} error={detail.error} onRetry={()=>detail.refetch()} rowKey={r=>r.storeNo} empty={c.empty}/></Drawer>
    <Drawer open={!!selected&&sub==="history"} onOpenChange={open=>{if(!open)setSub(null);}} title={c.history} desc={selected??undefined}><DataTable columns={historyCols} rows={detail.data?.sources} loading={detail.isLoading} error={detail.error} onRetry={()=>detail.refetch()} rowKey={r=>r.sourceNo} empty={c.empty}/></Drawer>
  </>;
}
