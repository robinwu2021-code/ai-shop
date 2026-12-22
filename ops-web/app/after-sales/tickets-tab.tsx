"use client";

// 售后工单与平台裁决：同一张售后表的两个视图，后者只看等平台介入的那些。
// 详情抽屉只读；裁决在 DecideDialog，恢复退款是一个确认框。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { canRecoverRefund, refundProgress } from "@/lib/refund-progress";
import { usePaging } from "@/lib/use-paging";
import { fmtTime, money } from "@/lib/utils";
import { notify } from "@/lib/notify";
import type { AfterSale } from "@/lib/types";
import { AfterSaleStatusBadge, useAfterSaleStatusMap, useAfterSaleTypeMap } from "@/components/status";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { type Column } from "@/components/ui/data-table";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { Notice } from "@/components/ui/notice";
import { StatRow, StatCard, IdCell } from "@/components/ui/misc";
import { StatusBadge } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { PagedTable } from "@/components/ui/paged-table";
import { DecideDialog, liabilityOptions } from "./decide-dialog";
import type { AfterSalesCopy } from "./copy";

export function TicketsTab({ c, canHandle, intervene = false }: {
  c: AfterSalesCopy; canHandle: boolean; intervene?: boolean;
}) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const liabilities = liabilityOptions(c);
  const typeMap = useAfterSaleTypeMap();
  const statusMap = useAfterSaleStatusMap();
  const { page, setPage, size, setSize } = usePaging();
  const [keyword, setKeyword] = useState("");
  const [type, setType] = useState("");
  const [status, setStatus] = useState("");
  const [current, setCurrent] = useState<AfterSale | null>(null);
  const [deciding, setDeciding] = useState<AfterSale | null>(null);

  const listQ = { keyword, type, status, page, size, intervene: intervene ? "1" : "" };
  const list = useQuery({ queryKey: ["after-sales", listQ], queryFn: () => api.listAfterSales(listQ) });

  const recover = useMutation({
    mutationFn: (afterSaleNo: string) => api.recoverAfterSale(afterSaleNo),
    onSuccess: (updated) => {
      setCurrent((prior) => prior?.afterSaleNo === updated.afterSaleNo ? updated : prior);
      qc.invalidateQueries({ queryKey: ["after-sales"] });
      notify.success(c.refundRecoverSubmitted);
    },
  });
  // 恢复的是**原来那笔**退款执行，不是新发一笔；确认框里把当前进度说清楚
  const askRecover = (a: AfterSale) => confirm({
    title: `${c.recoverRefund} ${a.documentNo ?? ""}`,
    desc: `${money(a.refundMinor)} · ${c[refundProgress(a)]}`,
    confirmText: c.recoverRefund,
    action: () => recover.mutateAsync(a.afterSaleNo),
  });
  const canDecide = (a: AfterSale) => a.status === "ARBITRATING" && canHandle;
  const canRecover = (a: AfterSale) => canHandle && !!a.refundExecution && canRecoverRefund(a);

  const columns: Column<AfterSale>[] = [
    { header: c.colAsNo, cell: (a) => <IdCell value={a.documentNo ?? ""} />, numeric: true, align: "start" },
    { header: c.colOrderNo, cell: (a) => <IdCell value={a.orderNo} />, numeric: true, align: "start" },
    { header: c.colMerchant, cell: (a) => a.merchantName },
    { header: c.colBuyer, cell: (a) => a.buyerNickname },
    { header: c.colType, cell: (a) => <StatusBadge map={typeMap} value={a.type} /> },
    { header: c.colAmount, cell: (a) => money(a.refundMinor), numeric: true },
    {
      header: c.colReason,
      width: "20rem",
      className: "whitespace-normal",
      cell: (a) => <span className="line-clamp-1 text-muted-foreground">{a.reason}</span>,
    },
    { header: c.colEvidence, cell: (a) => a.images.length, numeric: true },
    {
      header: c.colLiability,
      // 未裁决时留"—"而不是空：空会被读成"判过了但没责任方"
      cell: (a) =>
        a.liability ? <Badge tone="info">{liabilities.find((o) => o.value === a.liability)?.label}</Badge> : <span className="text-muted-foreground">—</span>,
    },
    { header: c.colCreatedAt, cell: (a) => fmtTime(a.createdAt) },
    { header: c.colStatus, cell: (a) => <AfterSaleStatusBadge value={a.status} /> },
    {
      header: c.colActions,
      cell: (a) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setCurrent(a)}>{c.actionView}</Button>
          {canDecide(a) && <Button size="sm" variant="ghost" onClick={() => setDeciding(a)}>{c.actionDecide}</Button>}
          <RowActions actions={[canRecover(a) && { label: c.recoverRefund, onSelect: () => void askRecover(a) }]} />
        </div>
      ),
    },
  ];

  const rows = list.data?.records ?? [];
  const interveneCount = rows.filter((a) => a.status === "ARBITRATING").length;
  const pendingAmount = rows.filter((a) => a.status !== "REFUNDED" && a.status !== "CLOSED").reduce((n, a) => n + a.refundMinor, 0);

  return (
    <>
      {intervene && <Notice className="mb-3">{c.interveneNotice}</Notice>}

      <StatRow>
        <StatCard label={c.kpiIntervene} value={interveneCount} sub={interveneCount > 0 ? c.kpiInterveneSub : c.kpiInterveneNone} tone={interveneCount > 0 ? "down" : undefined} />
        <StatCard label={c.kpiPending} value={money(pendingAmount)} sub={c.kpiPendingSub} />
        <StatCard label={c.kpiPageCount} value={rows.length} />
      </StatRow>

      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchPlaceholder}>
        <FilterSelect aria-label={c.filterType} value={type} onChange={(v) => { setType(v); setPage(1); }} options={typeMap} allLabel={c.filterTypeAll} />
        {!intervene && (
          <FilterSelect aria-label={c.filterStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }} options={statusMap} allLabel={c.filterStatusAll} />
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
        rowKey={(a) => a.afterSaleNo}
        empty={intervene ? c.emptyIntervene : c.emptyTickets}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current ? `${current.documentNo ?? ""} · ${current.merchantName}` : ""}
        desc={current ? fill(c.drawerOrder, { no: current.orderNo }) : undefined}
        width="w-[560px]"
        footer={current && (canDecide(current) || canRecover(current)) ? (
          <>
            {canRecover(current) && <Button variant="outline" onClick={() => void askRecover(current)}>{c.recoverRefund}</Button>}
            {canDecide(current) && <Button onClick={() => setDeciding(current)}>{c.actionDecide}</Button>}
          </>
        ) : null}
      >
        {current && (
          <div>
            <DrawerSection first title={c.secTicket} desc={c.secTicketDesc}>
            <FieldGrid>
              <Field className="mb-3" label={c.colType}><StatusBadge map={typeMap} value={current.type} /></Field>
              <Field className="mb-3" label={c.colStatus}><AfterSaleStatusBadge value={current.status} /></Field>
              <Field className="mb-3" label={c.colBuyer}>{current.buyerNickname}</Field>
              <Field className="mb-3" label={c.colAmount}>{money(current.refundMinor)}</Field>
              <Field className="mb-3" label={c.colEvidence}>{current.images.length ? fill(c.evidenceCount, { n: current.images.length }) : c.none}</Field>
            </FieldGrid>
            <Field className="mb-0" label={c.fieldReason}><p className="whitespace-pre-wrap">{current.reason}</p></Field>
            </DrawerSection>

            {current.refundExecution && (
              <DrawerSection title={c.refundExecution}>
                <p>{c[refundProgress(current)]}</p>
                <p className="txt-caption text-muted-foreground">{current.refundExecution.executionNo}</p>
                <p className="txt-caption text-muted-foreground">{[current.refundExecution.errorCode, current.refundExecution.resourceErrorCode].filter(Boolean).join(" · ")}</p>
              </DrawerSection>
            )}

            <DrawerSection title={c.secResult}>
              <Field label={c.fieldLiability}>
                {current.liability ? liabilities.find((o) => o.value === current.liability)?.label : c.liabilityUndecided}
              </Field>
              {current.liability && (
                <Field label={c.fieldRefund}>
                  {current.status === "CLOSED" ? c.refundRejected : c.refundDecided}
                </Field>
              )}
              <Field className="mb-0" label={c.fieldVerdict}>{current.verdict || "—"}</Field>
            </DrawerSection>
          </div>
        )}
      </Drawer>

      {deciding && (
        <DecideDialog c={c} sale={deciding} onClose={() => setDeciding(null)}
          onDone={() => { setDeciding(null); setCurrent(null); }} />
      )}
      {dialog}
    </>
  );
}
