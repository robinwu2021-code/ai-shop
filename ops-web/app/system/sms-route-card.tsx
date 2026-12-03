"use client";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { ConfigCard } from "@/components/ui/config-card";
import { DataTable, type Column } from "@/components/ui/data-table";
import type { SmsRoute } from "@/lib/types";
import type { SYSTEM_COPY } from "./copy";

/** 短信按号码区号路由（TDD-短信按号码区号路由）：只读，路由表在部署配置 SHOP_SMS_ROUTES 里改 */
export function SmsRouteCard({c}:{c:typeof SYSTEM_COPY.zh}) {
  const q=useQuery({queryKey:["sms-routes"],queryFn:()=>api.smsRoutes()});
  const columns:Column<SmsRoute>[]=[
    {header:c.smsRoutePrefix,cell:(r)=>r.prefix},
    {header:c.smsRouteChannel,cell:(r)=>r.channel},
    {header:c.smsRouteReady,cell:(r)=>r.ready?c.smsRouteReadyYes:c.smsRouteReadyNo},
  ];
  return <ConfigCard className="mt-4" title={c.smsRouteTitle} notice={c.smsRouteNotice}>
    <DataTable columns={columns} rows={q.data} loading={q.isLoading} error={q.error} onRetry={()=>q.refetch()} rowKey={(r)=>r.prefix} empty={c.smsRouteEmpty}/>
  </ConfigCard>;
}
