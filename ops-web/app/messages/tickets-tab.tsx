"use client";

// 客服工单。详情只读；分派、登记代客操作、关闭各自独立，列表与详情底栏都能打开。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import type { Ticket } from "@/lib/types";
import { TicketStatusBadge, useTicketStatusMap } from "@/components/status";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { type Column } from "@/components/ui/data-table";
import { Drawer, Field, FieldGrid } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { MessageCopy } from "./copy";
import { AssignTicketDialog, ProxyActionDialog } from "./ticket-dialogs";
import { TicketDiagnostics } from "./ticket-diagnostics";

export function TicketsTab({ c, canHandle }: { c: MessageCopy; canHandle: boolean }) {
  const qc = useQueryClient();
  const statusMap = useTicketStatusMap();
  const [keyword, setKeyword] = useState("");
  const [status, setStatus] = useState("");
  const [source, setSource] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [current, setCurrent] = useState<Ticket | null>(null);
  /** 写动作的弹窗，一次只开一个 */
  const [action, setAction] = useState<{ kind: "assign" | "proxy"; ticket: Ticket } | null>(null);

  const q = { keyword, status, source, page, size };
  const list = useQuery({ queryKey: ["tickets", q], queryFn: () => api.listTickets(q) });

  const editable = (t: Ticket) => canHandle && t.status !== "CLOSED";
  /** 详情开着就换成最新的那份；从列表直接操作的不顺带打开详情 */
  const done = (t: Ticket) => { setAction(null); setCurrent((p) => (p ? t : p)); };

  const { confirm, dialog } = useConfirm();
  const closeTicket = useMutation({
    mutationFn: (no: string) => api.closeTicket(no),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["tickets"] }); setCurrent(null); notify.success(c.toastTicketClosed); },
  });
  const askClose = (t: Ticket) => void confirm({
    title: c.confirmCloseTicket, desc: `${t.ticketNo} · ${t.title}`,
    danger: true, confirmText: c.btnCloseTicket,
    action: () => closeTicket.mutateAsync(t.ticketNo),
  });

  /** 分类码冻结四个（已拍板 P4）；读到不认识的按「其他」显示，以后加码不用改这里也不会露出生码 */
  const categoryLabel = (code: string) =>
    ({ BUG: c.categoryBUG, PAYMENT: c.categoryPAYMENT, IDEA: c.categoryIDEA }[code] ?? c.categoryOTHER);
  const sourceOptions = [
    { value: "C_USER", label: c.sourceConsumer },
    { value: "B_MERCHANT", label: c.sourceMerchant },
  ];

  const columns: Column<Ticket>[] = [
    { header: c.colTicketNo, cell: (t) => t.ticketNo, numeric: true, align: "start" },
    { header: c.colTitle, cell: (t) => t.title, className: "whitespace-normal", width: "20rem" },
    { header: c.colUser, cell: (t) => t.userNickname },
    // 来源 / 分类 / 门店 / 版本·平台：商户 App 回报才有后三列（TDD-商户App问题回报与版本 F7）
    { header: c.colSource, cell: (t) => (t.source === "B_MERCHANT"
      ? <Badge tone="info">{c.sourceMerchant}</Badge> : <span className="text-muted-foreground">{c.sourceConsumer}</span>) },
    { header: c.colCategory, cell: (t) => (t.category ? categoryLabel(t.category) : "—") },
    { header: c.colStore, cell: (t) => (t.storeDropped
      ? <Badge tone="warning">{c.storeDroppedBadge}</Badge> : t.storeNo ?? "—") },
    { header: c.colClient, cell: (t) => (t.clientVersion ? `${t.clientVersion} · ${t.clientPlatform ?? "—"}` : "—") },
    { header: c.colOrder, cell: (t) => t.orderNo ?? "—" },
    { header: c.colAssignee, cell: (t) => t.assignee ?? <span className="text-[var(--warning)]">{c.unassigned}</span> },
    {
      header: c.colProxy,
      // 代客操作是替用户改数据/退款，有几条要能一眼看见（矩阵 P-14.2.3）
      cell: (t) => (t.proxyActions?.length ? <Badge tone="info">{fill(c.proxyCount, { n: t.proxyActions.length })}</Badge> : <span className="text-muted-foreground">{c.none}</span>),
    },
    { header: c.colStatus, cell: (t) => <TicketStatusBadge value={t.status} /> },
    {
      header: c.colActions,
      cell: (t) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setCurrent(t)}>{c.actionView}</Button>
          {editable(t) && <Button size="sm" variant="ghost" onClick={() => setAction({ kind: "assign", ticket: t })}>{c.btnAssign}</Button>}
          <RowActions actions={[
            editable(t) && { label: c.fieldProxy, onSelect: () => setAction({ kind: "proxy", ticket: t }) },
            editable(t) && { label: c.btnCloseTicket, danger: true, onSelect: () => askClose(t) },
          ]} />
        </div>
      ),
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchTickets}>
        <FilterSelect aria-label={c.filterStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }} options={statusMap} allLabel={c.filterStatusAll} />
        <FilterSelect aria-label={c.colSource} value={source} onChange={(v) => { setSource(v); setPage(1); }} options={sourceOptions} allLabel={c.filterSourceAll} />
      </Toolbar>
      <PagedTable
        query={list} page={page} size={size} onPage={setPage} onSize={setSize} loading={list.isLoading}
        columns={columns} rowKey={(t) => t.ticketNo} empty={c.emptyTickets}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current?.title ?? ""}
        desc={current ? `${current.ticketNo} · ${current.userNickname}` : undefined}
        width="w-[560px]"
        footer={current && editable(current) ? (
          <>
            <Button variant="destructive" onClick={() => askClose(current)}>{c.btnCloseTicket}</Button>
            <Button variant="outline" onClick={() => setAction({ kind: "proxy", ticket: current })}>{c.fieldProxy}</Button>
            <Button onClick={() => setAction({ kind: "assign", ticket: current })}>{c.btnAssign}</Button>
          </>
        ) : null}
      >
        {current && (
          <>
            <FieldGrid>
              <Field className="mb-3" label={c.colStatus}><TicketStatusBadge value={current.status} /></Field>
              <Field className="mb-3" label={c.colAssignee}>{current.assignee ?? c.unassigned}</Field>
              <Field className="mb-3" label={c.colOrder}>{current.orderNo ?? "—"}</Field>
              {current.source === "B_MERCHANT" && (
                <>
                  <Field className="mb-3" label={c.colCategory}>{current.category ? categoryLabel(current.category) : "—"}</Field>
                  <Field className="mb-3" label={c.colStore}>
                    {current.storeDropped ? <Badge tone="warning">{c.storeDroppedBadge}</Badge> : current.storeNo ?? "—"}
                  </Field>
                  <Field className="mb-3" label={c.colClient}>
                    {current.clientVersion ? `${current.clientVersion} · ${current.clientPlatform ?? "—"}` : "—"}
                  </Field>
                </>
              )}
            </FieldGrid>

            {current.source === "B_MERCHANT" && (
              <Field className="mb-4" label={c.fieldDiagnostics}>
                <TicketDiagnostics key={current.ticketNo} ticketNo={current.ticketNo} c={c} />
              </Field>
            )}

            <Field label={c.fieldProxyLog}>
              {current.proxyActions?.length ? (
                <ul className="list-inside list-disc space-y-1">
                  {current.proxyActions.map((a, i) => <li key={i}>{a}</li>)}
                </ul>
              ) : c.none}
            </Field>
          </>
        )}
      </Drawer>

      {action?.kind === "assign" && <AssignTicketDialog c={c} ticket={action.ticket} onClose={() => setAction(null)} onDone={done} />}
      {action?.kind === "proxy" && <ProxyActionDialog c={c} ticket={action.ticket} onClose={() => setAction(null)} onDone={done} />}
      {dialog}
    </>
  );
}
