"use client";

// 信用档案（P-11.1.5）：**只读的判断依据**。违规处置是动作，在 ban-tab ——
// 合成一页的话，翻档案的人会顺手点处置，而这两件事本该由不同的人在不同的时点做。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { fmtTime } from "@/lib/utils";
import { MAX_MERCHANT_BREACH } from "@/lib/constants";
import type { Merchant } from "@/lib/types";
import { usePaging } from "@/lib/use-paging";
import type { Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection } from "@/components/ui/drawer";
import { StatusBadge } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { PagedTable } from "@/components/ui/paged-table";
import type { MerchantsCopy } from "./copy";
import { MerchantBrief } from "./merchant-brief";
import { violationActionMap, violationTypeMap } from "./violation-maps";

/** 信用档案：只读。它是处置的依据，不是处置本身。 */
export function CreditTab({ c }: { c: MerchantsCopy }) {
  const typeMap = violationTypeMap(c);
  const actionMap = violationActionMap(c);
  const [keyword, setKeyword] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [current, setCurrent] = useState<Merchant | null>(null);

  const q = { keyword, page, size };
  const list = useQuery({ queryKey: ["merchants", q], queryFn: () => api.listMerchants(q) });
  const history = useQuery({
    queryKey: ["violations", current?.merchantNo],
    queryFn: () => api.listViolations({ merchantNo: current!.merchantNo }),
    enabled: !!current,
  });

  const columns: Column<Merchant>[] = [
    { header: c.colNo, cell: (m) => m.merchantNo, numeric: true, align: "start" },
    { header: c.colName, cell: (m) => m.name },
    { header: c.colCommunity, cell: (m) => m.communityNos.join("、") },
    {
      header: c.colBreach,
      cell: (m) =>
        m.breachCount >= MAX_MERCHANT_BREACH
          ? <Badge tone="danger">{fill(c.breachTimes, { n: m.breachCount })}</Badge>
          : fill(c.breachTimes, { n: m.breachCount }),
      numeric: true,
    },
    {
      /*
       * 责任归属：**这一列决定了「毁约次数」旁边那些分该不该算在他头上**。
       * 归集路径下平台是销售主体，服务与时效是平台在做 ——
       * 拿它考核供应商是拿他控制不了的事罚他。
       * 而分照常展示给消费者：那是他们的真实体验，藏起来的后果是没人为它负责。
       */
      header: c.colBorne,
      cell: (m) =>
        m.fundsMode === "AGGREGATED"
          ? <Badge tone="warning">{c.bornePlatform}</Badge>
          : <span className="text-muted-foreground">{c.borneMerchant}</span>,
    },
    {
      header: c.colVerified,
      cell: (m) => (m.verified ? <Badge tone="success">{c.badgeVerified}</Badge> : <span className="text-muted-foreground">{c.badgeUnverified}</span>),
    },
    {
      header: c.colSettleReady,
      cell: (m) => (m.settleAccountReady == null ? c.settleUnknown : m.settleAccountReady ? c.settleReady : <Badge tone="warning">{c.settleNotReady}</Badge>),
    },
    {
      header: c.colActions,
      cell: (m) => <Button size="sm" variant="ghost" onClick={() => setCurrent(m)}>{c.actionCredit}</Button>,
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchPlaceholder} />
      <PagedTable
        query={list}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={list.isLoading}
        columns={columns}
        rowKey={(m) => m.merchantNo}
        empty={c.empty}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current ? fill(c.creditTitle, { name: current.name }) : ""}
        width="w-[560px]"
      >
        {current && (
          <div>
            <DrawerSection first title={c.secBrief}>
              <MerchantBrief c={c} m={current} />
            </DrawerSection>
            <DrawerSection title={c.secViolations}>
              {history.isLoading && <p className="txt-caption text-muted-foreground">{c.loading}</p>}
              {history.data?.records.length === 0 && <p className="txt-caption text-muted-foreground">{c.noViolation}</p>}
              <ul className="space-y-3">
                {history.data?.records.map((v) => (
                  <li key={v.violationNo} className="border-l-2 border-border pl-3">
                    <div className="flex items-center gap-2">
                      <StatusBadge map={typeMap} value={v.type} />
                      <StatusBadge map={actionMap} value={v.action} />
                    </div>
                    <p className="mt-1 txt-body">{v.detail}</p>
                    <p className="txt-caption text-muted-foreground">{fmtTime(v.at)} · {v.operator}</p>
                  </li>
                ))}
              </ul>
            </DrawerSection>
          </div>
        )}
      </Drawer>
    </>
  );
}
