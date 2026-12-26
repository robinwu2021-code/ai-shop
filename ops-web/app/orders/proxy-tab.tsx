"use client";

// 代客下单 / 代客取消（矩阵 P-4.1.5）。
//
// 两件事放一起，因为客服接的是同一通电话：「帮我下一单」和「帮我把那单取消」。
//
// ⚠️ 四条硬规则在后端（PlatformOrderService#createProxyOrder），页面只是不给入口：
//   - **必须先选到顾客本人**（按手机后四位在人档里找）—— 没绑账号的下不了单：
//     那样的订单没有主人，顾客在 C 端看不到、付不了款、也退不了；
//   - **不代付款**：默认线下付（当面付给商家），线上付则由顾客自己在 App 里付；
//   - **不代用券、不代扣积分** —— 那是顾客的资产；
//   - **不代填地址**：只能到点自取，要送货得顾客自己下单（地址得他自己选）。
import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { useCan } from "@/lib/use-can";
import { fill } from "@/lib/use-copy";
import { money, orderMoney } from "@/lib/utils";
import type { Order } from "@/lib/types";
import { PROXY_CANCELLABLE } from "@/lib/types";
import { usePaging } from "@/lib/use-paging";
import { OrderStatusBadge } from "@/components/status";
import { type Column } from "@/components/ui/data-table";
import { Toolbar } from "@/components/ui/toolbar";
import { HelpNote } from "@/components/ui/help-note";
import { Button } from "@/components/ui/button";
import { PagedTable } from "@/components/ui/paged-table";
import { IdCell } from "@/components/ui/misc";
import type { OrdersCopy } from "./copy";
import { merchantText } from "./merchant-text";
import { ProxyCancelDrawer } from "./proxy-cancel-drawer";
import { ProxyCreateDrawer } from "./proxy-create-drawer";
import { ProxyLimitDialog } from "./proxy-limit-dialog";

export function ProxyTab({ c, canProxy }: { c: OrdersCopy; canProxy: boolean }) {
  const qc = useQueryClient();
  const [keyword, setKeyword] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [cancelling, setCancelling] = useState<{ order: Order; session: string } | null>(null);
  const [creating, setCreating] = useState(false);
  const [editingLimit, setEditingLimit] = useState(false);

  /*
   * 限额（M6）。**读它谁都给看** —— 客服该知道天花板在哪，
   * 而不是在被拒的那一刻才第一次听说有这回事。改它要平台参数权限。
   */
  const limit = useQuery({ queryKey: ["proxy-limit"], queryFn: () => api.getProxyLimit() });
  const canEditLimit = useCan()("system:param:update");
  const limitText = limit.data
    ? fill(c.limitSummary, { amount: money(limit.data.maxAmountMinor), n: limit.data.maxPerDay })
    : "";

  const q = { keyword, page, size };
  const list = useQuery({ queryKey: ["orders", q], queryFn: () => api.listOrders(q) });

  const columns: Column<Order>[] = [
    { header: c.colSubOrderNo, cell: (o) => <IdCell value={o.orderNo} />, numeric: true, align: "start" },
    { header: c.colMerchant, cell: merchantText },
    { header: c.colBuyer, cell: (o) => o.buyerNickname },
    { header: c.colPaid, cell: (o) => orderMoney(o.payAmount, o.currency), numeric: true },
    { header: c.colStatus, cell: (o) => <OrderStatusBadge value={o.status} /> },
    {
      header: c.colActions,
      // 只有状态机允许取消的单才给按钮：已完成的要走售后，摆个会报错的按钮是在骗人点一次
      cell: (o) =>
        canProxy && PROXY_CANCELLABLE.includes(o.status) ? (
          <Button size="sm" variant="outline" onClick={() => {
            setCancelling({ order: o, session: crypto.randomUUID() });
          }}>
            {c.actionProxyCancel}
          </Button>
        ) : <span className="text-muted-foreground">{c.none}</span>,
    },
  ];

  return (
    <>
      <HelpNote className="mb-3">{c.proxyNotice}</HelpNote>
      {limitText && <p className="mb-3 txt-caption text-muted-foreground">{limitText}</p>}

      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchPlaceholder}
        onAdd={canProxy ? () => setCreating(true) : undefined} addLabel={c.btnProxyCreate}>
        {canEditLimit && limit.data && (
          <Button size="sm" variant="outline" onClick={() => setEditingLimit(true)}>{c.limitEdit}</Button>
        )}
      </Toolbar>
      <PagedTable
        query={list}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={list.isLoading}
        columns={columns}
        rowKey={(o) => o.orderNo}
        empty={c.empty}
      />

      <ProxyCreateDrawer c={c} open={creating} limitText={limitText} onClose={() => setCreating(false)} />
      {editingLimit && limit.data && <ProxyLimitDialog c={c} limit={limit.data} onClose={() => setEditingLimit(false)} />}

      {cancelling && <ProxyCancelDrawer key={cancelling.session} order={cancelling.order}
        session={cancelling.session} c={c} onClose={() => setCancelling(null)}
        onCancelled={(submittedSession) => {
          qc.invalidateQueries({ queryKey: ["orders"] });
          setCancelling((current) => current?.session === submittedSession ? null : current);
          notify.success(c.toastProxyCancelled);
        }} />}
    </>
  );
}
