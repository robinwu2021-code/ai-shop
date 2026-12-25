"use client";

// 求团需求：看到 +1 人数够的，指派一家商家来报价。
import { majorToMinor } from "@ai-shop/core/money";
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import type { DemandOrder } from "@/lib/types";
import { DemandStatusBadge, useDemandStatusMap } from "@/components/status";
import { Button } from "@/components/ui/button";
import { type Column } from "@/components/ui/data-table";
import { FilterSelect } from "@/components/ui/filter-select";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { GroupsCopy } from "./copy";

export function DemandsTab({ c, canAssign }: { c: GroupsCopy; canAssign: boolean }) {
  const statusMap = useDemandStatusMap();
  const [keyword, setKeyword] = useState("");
  const [status, setStatus] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [assigning, setAssigning] = useState<DemandOrder | null>(null);

  const q = { keyword, status, page, size };
  const list = useQuery({ queryKey: ["demands", q], queryFn: () => api.listDemands(q) });

  const columns: Column<DemandOrder>[] = [
    { header: c.colDemandNo, cell: (d) => d.demandNo, numeric: true, align: "start" },
    { header: c.colDemand, cell: (d) => d.title, className: "whitespace-normal", width: "20rem" },
    { header: c.colInitiator, cell: (d) => d.initiatorNickname },
    { header: c.colCommunity, cell: (d) => d.pickupName },
    // +1 人数是撮合的依据：人多才值得让商家去备货
    { header: c.colPlusOne, cell: (d) => d.plusOneCount, numeric: true },
    { header: c.colQuoteCount, cell: (d) => d.quoteCount, numeric: true },
    { header: c.colCreatedAt, cell: (d) => fmtTime(d.createdAt) },
    { header: c.colStatus, cell: (d) => <DemandStatusBadge value={d.status} /> },
    {
      header: c.colActions,
      cell: (d) =>
        canAssign && (d.status === "COLLECTING" || d.status === "QUOTED") ? (
          <Button size="sm" variant="ghost" onClick={() => setAssigning(d)}>{c.actionAssign}</Button>
        ) : <span className="text-muted-foreground">—</span>,
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchDemands}>
        <FilterSelect aria-label={c.filterStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }} options={statusMap} allLabel={c.filterStatusAll} />
      </Toolbar>
      <PagedTable
        query={list} page={page} size={size} onPage={setPage} onSize={setSize} loading={list.isLoading}
        columns={columns} rowKey={(d) => d.demandNo} empty={c.emptyDemands}
      />
      {assigning && <AssignQuoteDialog c={c} demand={assigning} onClose={() => setAssigning(null)} />}
    </>
  );
}

function AssignQuoteDialog({ c, demand, onClose }: { c: GroupsCopy; demand: DemandOrder; onClose: () => void }) {
  const qc = useQueryClient();
  const [form, setForm] = useState({ merchantNo: "", price: "", minQty: "10", validDays: "7" });
  // 可指派商家来自真实列表，不再在页面里写死候选池 ——
  // 写死的那份既是**数据混进了代码**，也让页面在英文下漏出中文店名。
  // size 100：一期候选池很小，够用且不分页。
  const merchants = useQuery({
    queryKey: ["merchants", "assignable"],
    // 状态词是 ACTIVE：APPROVED 是进件申请单的词，商家档案上没有 —— 写错就是空下拉框
    queryFn: () => api.listMerchants({ size: 100, status: "ACTIVE" }),
  });
  const assign = useMutation({
    mutationFn: () =>
      api.assignQuote({
        demandNo: demand.demandNo,
        merchantNo: form.merchantNo,
        price: majorToMinor(form.price),
        minQty: Number(form.minQty),
        validDays: Number(form.validDays),
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["demands"] });
      qc.invalidateQueries({ queryKey: ["quotes"] });
      notify.success(c.toastAssigned);
      onClose();
    },
  });
  const positiveInt = (v: string) => /^[1-9]\d*$/.test(v.trim());
  const valid = !!form.merchantNo && majorToMinor(form.price) > 0 && positiveInt(form.minQty) && positiveInt(form.validDays);
  return (
    <FormDialog
      open title={fill(c.assignTitle, { title: demand.title })}
      desc={fill(c.assignDesc, { community: demand.pickupName, n: demand.plusOneCount })}
      onClose={onClose} submitText={c.btnConfirmAssign} submitting={assign.isPending} disabled={!valid} onSubmit={() => assign.mutate()}
    >
      <div className="space-y-1">
        <Label htmlFor="as-merchant" required>{c.fieldAssignMerchant}</Label>
        <Select id="as-merchant" className="w-full" value={form.merchantNo}
          onChange={(e) => { const merchantNo = e.target.value; setForm((p) => ({ ...p, merchantNo })); }}>
          <option value="">{merchants.isPending ? "…" : c.assignPickMerchant}</option>
          {(merchants.data?.records ?? []).map((m) => <option key={m.merchantNo} value={m.merchantNo}>{m.name}</option>)}
        </Select>
        {merchants.error && <p role="alert" className="txt-caption text-destructive">{merchants.error.message}</p>}
        <p className="txt-caption text-muted-foreground">{c.assignHint}</p>
      </div>
      <div className="space-y-1">
        <Label htmlFor="as-price" required>{c.fieldAssignPrice}</Label>
        <Input id="as-price" className="w-full" value={form.price}
          onChange={(e) => { const price = e.target.value; setForm((p) => ({ ...p, price })); }} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="as-qty" required>{c.fieldAssignQty}</Label>
        <Input id="as-qty" className="w-full" value={form.minQty}
          onChange={(e) => { const minQty = e.target.value; setForm((p) => ({ ...p, minQty })); }} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="as-days" required>{c.fieldAssignDays}</Label>
        <Input id="as-days" className="w-full" value={form.validDays}
          onChange={(e) => { const validDays = e.target.value; setForm((p) => ({ ...p, validDays })); }} />
      </div>
    </FormDialog>
  );
}
