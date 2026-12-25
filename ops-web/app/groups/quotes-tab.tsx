"use client";

// 报价与改价记录。改价要填新价 + 理由，用弹窗；记毁约只填事实，走带说明的确认框。
import { majorToMinor, toMajorText } from "@ai-shop/core/money";
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { MAX_QUOTE_PRICE_CHANGES } from "@/lib/constants";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime, money } from "@/lib/utils";
import type { Quote } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { GroupsCopy } from "./copy";

export function QuotesTab({ c, canManage }: { c: GroupsCopy; canManage: boolean }) {
  const qc = useQueryClient();
  const [keyword, setKeyword] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [pricing, setPricing] = useState<Quote | null>(null);

  const q = { keyword, page, size };
  const list = useQuery({ queryKey: ["quotes", q], queryFn: () => api.listQuotes(q) });

  const breach = useMutation({
    mutationFn: (v: { quoteNo: string; detail: string }) => api.markQuoteBreached(v.quoteNo, v.detail),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["quotes"] }); notify.success(c.toastBreachLogged); },
  });
  const { confirm, dialog } = useConfirm();
  const askBreach = (x: Quote) => void confirm({
    title: fill(c.confirmBreachTitle, { name: x.merchantName }),
    desc: c.confirmBreachDesc,
    danger: true,
    confirmText: c.confirmBreachOk,
    // 后端要求写事实：没有事实的毁约记录，商家申诉时站不住
    requireReason: true,
    reasonHint: c.breachReasonHint,
    action: (reason) => breach.mutateAsync({ quoteNo: x.quoteNo, detail: reason }),
  });

  const columns: Column<Quote>[] = [
    { header: c.colQuoteNo, cell: (q) => q.quoteNo, numeric: true, align: "start" },
    { header: c.colDemand, cell: (q) => q.demandTitle, className: "whitespace-normal", width: "18rem" },
    { header: c.colMerchant, cell: (q) => q.merchantName },
    { header: c.colUnitPrice, numeric: true, cell: (q) => money(q.price) },
    { header: c.colMinQty, cell: (q) => q.minQty, numeric: true },
    {
      header: c.colPriceChanges,
      numeric: true,
      // 改价本身不违规（ADR-003），但次数是信号：到上限就锁，且列表里要看得见
      cell: (q) =>
        q.priceChanges >= MAX_QUOTE_PRICE_CHANGES
          ? <Badge tone="danger">{fill(c.priceLocked, { n: q.priceChanges })}</Badge>
          : q.priceChanges > 0
            ? <Badge tone="warning">{q.priceChanges}</Badge>
            : <span className="text-muted-foreground">0</span>,
    },
    { header: c.colValidTo, cell: (q) => fmtTime(q.validTo) },
    { header: c.colBreach, cell: (q) => (q.breached ? <Badge tone="danger">{c.breached}</Badge> : <span className="text-muted-foreground">{c.notBreached}</span>) },
    {
      header: c.colActions,
      cell: (q) => (canManage ? (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setPricing(q)}>{c.actionChangePrice}</Button>
          <RowActions actions={[!q.breached && { label: c.actionBreach, danger: true, onSelect: () => askBreach(q) }]} />
        </div>
      ) : <span className="text-muted-foreground">—</span>),
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchQuotes} />
      <PagedTable
        query={list} page={page} size={size} onPage={setPage} onSize={setSize} loading={list.isLoading}
        columns={columns} rowKey={(q) => q.quoteNo} empty={c.emptyQuotes}
      />
      {pricing && <ChangePriceDialog c={c} quote={pricing} onClose={() => setPricing(null)} />}
      {dialog}
    </>
  );
}

/**
 * reason 与新价一起收：后端要求它（平台改的是商家对买家的报价，
 * 改价历史公示给用户看，一笔没有说明的平台改价解释不了），空理由 10400。
 */
function ChangePriceDialog({ c, quote, onClose }: { c: GroupsCopy; quote: Quote; onClose: () => void }) {
  const qc = useQueryClient();
  const [value, setValue] = useState(toMajorText(quote.price));
  const [reason, setReason] = useState("");
  const save = useMutation({
    mutationFn: () => api.changeQuotePrice(quote.quoteNo, majorToMinor(value), reason.trim()),
    onSuccess: (r) => {
      qc.invalidateQueries({ queryKey: ["quotes"] });
      notify.success(fill(c.toastPriceChanged, { n: r.priceChanges }));
      onClose();
    },
  });
  return (
    <FormDialog open title={c.actionChangePrice} desc={`${quote.quoteNo} · ${quote.merchantName}`} onClose={onClose}
      submitText={c.confirmChangePrice} submitting={save.isPending} disabled={!reason.trim()} onSubmit={() => save.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="qt-price" required>{c.ariaNewPrice}</Label>
        <Input id="qt-price" className="w-full" value={value} onChange={(e) => setValue(e.target.value)} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="qt-reason" required>{c.ariaPriceReason}</Label>
        <Input id="qt-reason" className="w-full" value={reason} placeholder={c.priceReasonPlaceholder} onChange={(e) => setReason(e.target.value)} />
      </div>
    </FormDialog>
  );
}
