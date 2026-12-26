"use client";

// 订单检索（矩阵 P-4.1）：子订单列表 + 只读详情 + 导出。订单在这里不改 ——
// 改状态在「异常订单」，代客取消在「代客下单」。
import { toMajorText } from "@ai-shop/core/money";
import { useState } from "react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { usePaging } from "@/lib/use-paging";
import { fill } from "@/lib/use-copy";
import { fmtTime, orderMoney } from "@/lib/utils";
import { exportCsv } from "@/lib/export-csv";
import type { Order } from "@/lib/types";
import { OrderStatusBadge, useFulfillmentTypeMap, useOrderStatusMap, useTrafficSourceMap } from "@/components/status";
import { type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { FilterSelect } from "@/components/ui/filter-select";
import { StatusBadge } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { HelpNote } from "@/components/ui/help-note";
import { Button } from "@/components/ui/button";
import { PagedTable } from "@/components/ui/paged-table";
import { IdCell } from "@/components/ui/misc";
import type { OrdersCopy } from "./copy";
import { merchantText } from "./merchant-text";

export function SearchTab({ c }: { c: OrdersCopy }) {
  const statusMap = useOrderStatusMap();
  const fulfillMap = useFulfillmentTypeMap();
  const trafficMap = useTrafficSourceMap();
  const [keyword, setKeyword] = useState("");
  const [status, setStatus] = useState("");
  const [fulfillType, setFulfillType] = useState("");
  /*
   * 门店筛选（P-11.2.1f）走 URL 参数，**不做全局下拉** ——
   * 平台有几千家店，下拉里选不出来；运营的问题从来是「这家店的单」，
   * 而他是从门店详情点过来的。后端与 OrderQ 早就有 storeNo，
   * 只是此前没有任何地方发它，是个死参数。
   */
  const sp = useSearchParams();
  const router = useRouter();
  const pathname = usePathname();
  const storeNo = sp.get("storeNo") ?? "";
  const { page, setPage, size, setSize } = usePaging();
  const [current, setCurrent] = useState<Order | null>(null);

  /** 从 URL 里去掉门店，而不是记一个「已清除」：切走页签再回来，本组件重挂，那个标记就丢了 */
  const clearStore = () => {
    const query = new URLSearchParams(sp.toString());
    query.delete("storeNo");
    const suffix = query.toString();
    router.replace(pathname + (suffix ? `?${suffix}` : ""), { scroll: false });
    setPage(1);
  };

  const q = { keyword, status, fulfillType, storeNo: storeNo || undefined, page, size };
  const list = useQuery({ queryKey: ["orders", q], queryFn: () => api.listOrders(q) });

  // 兄弟单：同一次结算按商家拆出的其它子订单（E3）。详情打开才查，不预取。
  const siblings = useQuery({
    queryKey: ["orders", "siblings", current?.parentNo],
    queryFn: () => api.listSiblingOrders(current!.parentNo!),
    // 门店单没有父单号，也就没有兄弟单可查
    enabled: !!current?.parentNo,
  });

  const columns: Column<Order>[] = [
    { header: c.colSubOrderNo, cell: (o) => <IdCell value={o.orderNo} />, numeric: true, align: "start" },
    { header: c.colMerchant, cell: merchantText },
    { header: c.colCommunity, cell: (o) => o.communityName || "—" },
    { header: c.colFulfill, cell: (o) => <StatusBadge map={fulfillMap} value={o.fulfillType} /> },
    { header: c.colTraffic, cell: (o) => <StatusBadge map={trafficMap} value={o.trafficSource} /> },
    { header: c.colBuyer, cell: (o) => o.buyerNickname || "—" },
    { header: c.colPaid, cell: (o) => orderMoney(o.payAmount, o.currency), numeric: true },
    { header: c.colStatus, cell: (o) => <OrderStatusBadge value={o.status} /> },
    { header: c.colCreatedAt, cell: (o) => fmtTime(o.createdAt) },
    {
      header: c.colActions,
      cell: (o) => (
        <Button size="sm" variant="outline" onClick={() => setCurrent(o)}>{c.actionDetail}</Button>
      ),
    },
  ];

  return (
    <>
      <HelpNote className="mb-3">{c.notice}</HelpNote>

      <Toolbar
        search={keyword}
        onSearch={(v) => { setKeyword(v); setPage(1); }}
        searchPlaceholder={c.searchPlaceholder}
        onExport={() =>
          exportCsv(
            c.exportSheet,
            [
              { header: c.colSubOrderNo, value: (o: Order) => o.orderNo },
              { header: c.exportParentNo, value: (o: Order) => o.parentNo },
              { header: c.colMerchant, value: merchantText },
              { header: c.colCommunity, value: (o: Order) => o.communityName },
              { header: c.colStatus, value: (o: Order) => statusMap[o.status].label },
              // 导出给财务对账用：给金额本身，不给带货币符号的展示串
              { header: c.exportPaidYuan, value: (o: Order) => toMajorText(o.payAmount) },
              { header: c.colCreatedAt, value: (o: Order) => o.createdAt },
            ],
            list.data?.records ?? [],
          )
        }
      >
        <FilterSelect aria-label={c.filterStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }} options={statusMap} allLabel={c.filterStatusAll} />
        <FilterSelect aria-label={c.filterFulfill} value={fulfillType} onChange={(v) => { setFulfillType(v); setPage(1); }} options={fulfillMap} allLabel={c.filterFulfillAll} />

      </Toolbar>

      {/*
        门店筛选是从门店详情带过来的，**必须显式回显 + 给得掉的出口** ——
        否则运营看到的是一份少了很多单的列表，而页面上没有任何线索说明为什么。
        不放进 Toolbar：那里的控件会被当成筛选项要求声明 toChip（design-tokens 那道闸），
        而这是一个「取消筛选」的动作，不是筛选控件本身。
      */}
      {storeNo && (
        <div className="mb-3">
          <Button size="sm" variant="outline"
                  onClick={clearStore}>
            {fill(c.storeFilterChip, { no: storeNo })} · {c.storeFilterClear}
          </Button>
        </div>
      )}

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

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current?.orderNo ?? ""}
        desc={current?.parentNo ? fill(c.drawerParent, { no: current.parentNo }) : undefined}
        width="w-[520px]"
      >
        {current && (
          <div>
            <DrawerSection first title={c.secOverview}>
            <FieldGrid>
              <Field className="mb-3" label={c.colStatus}><OrderStatusBadge value={current.status} /></Field>
              <Field className="mb-3" label={c.colPaid}><span className="tabular-nums">{orderMoney(current.payAmount, current.currency)}</span></Field>
              <Field className="mb-3" label={c.colMerchant}>{merchantText(current)}</Field>
              <Field className="mb-3" label={c.colCommunity}>{current.communityName || "—"}</Field>
              <Field className="mb-3" label={c.colFulfill}><StatusBadge map={fulfillMap} value={current.fulfillType} /></Field>
              <Field className="mb-3" label={c.fieldPickup}>{current.pickupNo || "-"}</Field>
              <Field className="mb-3" label={c.colTraffic}><StatusBadge map={trafficMap} value={current.trafficSource} /></Field>
              <Field className="mb-3" label={c.fieldPaidAt}>{fmtTime(current.paidAt)}</Field>
            </FieldGrid>
            </DrawerSection>

            <DrawerSection title={c.secItems}>
              <div className="space-y-1 txt-body">
                {current.items.map((it) => (
                  <div key={it.skuNo} className="flex items-center justify-between gap-3">
                    <span className="truncate">{it.title}</span>
                    <span className="shrink-0 tabular-nums text-muted-foreground">
                      ×{it.qty} · {orderMoney(it.price, current.currency)}
                    </span>
                  </div>
                ))}
              </div>
            </DrawerSection>

            <DrawerSection title={c.secSiblings} desc={c.secSiblingsDesc}>
              {siblings.isLoading ? (
                <span className="text-muted-foreground">{c.loading}</span>
              ) : (
                <div className="space-y-1">
                  {(siblings.data ?? []).filter((s) => s.orderNo !== current.orderNo).map((s) => (
                    <button
                      key={s.orderNo}
                      type="button"
                      onClick={() => setCurrent(s)}
                      className="focus-ring flex w-full items-center justify-between gap-3 rounded-field px-2 py-1 text-start transition-colors hover:bg-accent"
                    >
                      <span className="truncate">{merchantText(s)}</span>
                      <span className="shrink-0 tabular-nums text-muted-foreground">{s.orderNo}</span>
                    </button>
                  ))}
                  {(siblings.data ?? []).length <= 1 && <span className="text-muted-foreground">{c.noSiblings}</span>}
                </div>
              )}
            </DrawerSection>
          </div>
        )}
      </Drawer>
    </>
  );
}
