"use client";

// 异常单处理（矩阵 P-4.1.4）。
//
// 抽屉只看（概况 + 干预记录），改状态在 InterveneDialog。
//
// ⚠️ 这个队列是**实时算出来的视图**（见 contracts/order.ts），所以处置完一条它自己就消失了，
// 不需要「标记已处理」这种动作 —— 那种按钮存在的地方，多半是把视图错做成了表。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { fmtTime, orderMoney } from "@/lib/utils";
import type { ExceptionKind, OrderException } from "@/lib/types";
import { usePaging } from "@/lib/use-paging";
import { OrderStatusBadge, useOrderStatusMap } from "@/components/status";
import { type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { FilterSelect } from "@/components/ui/filter-select";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { HelpNote } from "@/components/ui/help-note";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { PagedTable } from "@/components/ui/paged-table";
import { IdCell } from "@/components/ui/misc";
import { InterveneDialog } from "./intervene-dialog";
import type { OrdersCopy } from "./copy";
import { merchantText } from "./merchant-text";

/** 异常成因 → 徽标。两类的处置方式不同：一类推状态，一类去查关单任务。 */
const useKindMap = (c: OrdersCopy): StatusMap<ExceptionKind> => ({
  STUCK: { label: c.kindStuck, tone: "warning" },
  PAY_TIMEOUT: { label: c.kindPayTimeout, tone: "danger" },
});

export function ExceptionTab({ c, canModify }: { c: OrdersCopy; canModify: boolean }) {
  const kindMap = useKindMap(c);
  const statusMap = useOrderStatusMap();
  const [keyword, setKeyword] = useState("");
  const [kind, setKind] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [current, setCurrent] = useState<OrderException | null>(null);
  const [intervening, setIntervening] = useState<OrderException | null>(null);

  const q = { keyword, kind, page, size };
  const list = useQuery({ queryKey: ["order-exceptions", q], queryFn: () => api.listExceptionOrders(q) });
  const history = useQuery({
    queryKey: ["order-interventions", current?.order.orderNo],
    queryFn: () => api.listOrderInterventions(current!.order.orderNo),
    enabled: !!current,
  });

  const columns: Column<OrderException>[] = [
    { header: c.colSubOrderNo, cell: (e) => <IdCell value={e.order.orderNo} />, numeric: true, align: "start" },
    { header: c.colKind, cell: (e) => <StatusBadge map={kindMap} value={e.kind} /> },
    { header: c.colStatus, cell: (e) => <OrderStatusBadge value={e.order.status} /> },
    {
      header: c.colStuck,
      numeric: true,
      // 卡了多久是这张表的重点：超阈多少倍决定先看哪条，所以给徽标而不是灰数字
      cell: (e) => <Badge tone="danger">{fill(c.stuckValue, { n: e.stuckMinutes })}</Badge>,
    },
    { header: c.colThreshold, cell: (e) => fill(c.stuckValue, { n: e.thresholdMinutes }), numeric: true },
    { header: c.colMerchant, cell: (e) => merchantText(e.order) },
    { header: c.colBuyer, cell: (e) => e.order.buyerNickname },
    { header: c.colPaid, cell: (e) => orderMoney(e.order.payAmount, e.order.currency), numeric: true },
    {
      header: c.colActions,
      cell: (e) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setCurrent(e)}>{c.actionDetail}</Button>
          {canModify && <Button size="sm" variant="ghost" onClick={() => setIntervening(e)}>{c.actionIntervene}</Button>}
        </div>
      ),
    },
  ];

  return (
    <>
      <HelpNote className="mb-3">{c.exceptionNotice}</HelpNote>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchException}>
        <FilterSelect aria-label={c.filterKind} value={kind} onChange={(v) => { setKind(v); setPage(1); }}
          options={kindMap} allLabel={c.filterKindAll} />
      </Toolbar>
      <PagedTable
        query={list}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={list.isLoading}
        columns={columns}
        rowKey={(e) => e.order.orderNo}
        empty={c.emptyException}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current ? fill(c.interveneTitle, { no: current.order.orderNo }) : ""}
        desc={current ? kindMap[current.kind].label : undefined}
        width="w-[560px]"
        footer={current && canModify ? <Button onClick={() => setIntervening(current)}>{c.actionIntervene}</Button> : null}
      >
        {current && (
          <>
            <DrawerSection first title={c.secOverview}>
              <FieldGrid>
                <Field label={c.colStatus}><OrderStatusBadge value={current.order.status} /></Field>
                <Field label={c.colStuck}>{fill(c.stuckValue, { n: current.stuckMinutes })}</Field>
                <Field label={c.colMerchant}>{merchantText(current.order)}</Field>
                <Field label={c.colBuyer}>{current.order.buyerNickname}</Field>
                <Field label={c.colPaid}>{orderMoney(current.order.payAmount, current.order.currency)}</Field>
                <Field label={c.colCreatedAt}>{fmtTime(current.order.createdAt)}</Field>
              </FieldGrid>
            </DrawerSection>

            <DrawerSection title={c.secHistory}>
              {history.isLoading && <p className="txt-caption text-muted-foreground">{c.loading}</p>}
              {history.data?.length === 0 && <p className="txt-caption text-muted-foreground">{c.noHistory}</p>}
              <ul className="space-y-2">
                {history.data?.map((h) => (
                  <li key={h.at} className="txt-caption text-muted-foreground">
                    {fmtTime(h.at)} · {h.operator} · {statusMap[h.from]?.label} → {statusMap[h.to]?.label} · {h.remark}
                  </li>
                ))}
              </ul>
            </DrawerSection>
          </>
        )}
      </Drawer>

      {intervening && (
        <InterveneDialog c={c} exception={intervening} onClose={() => setIntervening(null)}
          onDone={() => { setIntervening(null); setCurrent(null); }} />
      )}
    </>
  );
}
