"use client";

// 运营端 · 电子发票 · 号段（台湾发票 P1 §6.1，I-O2）。字轨按店：每家店只用本店专用号段与主体共用（"*"）号段。
// 看：按主体、期别、门店列号段，汇总各店本期余量；改：按店领号（供应商有 ALLOCATE_RANGE 时）、把没用过的 "*" 号段改派到门店。
import { Suspense, useState, type FormEvent } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import { useQuery } from "@tanstack/react-query";
import { api, IS_MOCK } from "@/lib/api";
import type { EInvoiceRange } from "@/lib/api/invoice-types";
import { useCan } from "@/lib/use-can";
import { useServerMenu, isPointUnimplemented } from "@/lib/stores/server-menu";
import { useCopy } from "@/lib/use-copy";
import { TabHeader } from "@/components/ui/tab-header";
import { Button } from "@/components/ui/button";
import { Input, Select } from "@/components/ui/input";
import { HelpNote } from "@/components/ui/help-note";
import { ErrorState, Skeleton } from "@/components/ui/misc";
import { DataTable, type Column } from "@/components/ui/data-table";
import { E_INVOICE_COPY } from "../copy";

const READ = "finance:invoice:read", VERIFY = "finance:invoice:verify";
const SHARED = "*";
type Copy = typeof E_INVOICE_COPY.zh;
const errorText = (e: unknown) => (e instanceof Error ? e.message : String(e));

export default function EInvoiceRangesPage() {
  return <Suspense fallback={null}><RangesInner/></Suspense>;
}

function RangesInner() {
  const c = useCopy(E_INVOICE_COPY), can = useCan();
  const closed = useServerMenu((s) => isPointUnimplemented(s.byHref, "/e-invoices"));
  return <div className="space-y-4">
    <TabHeader tabs={[{ key: "ranges", label: c.rangesTitle }]} value="ranges" onChange={() => undefined} desc={c.rangesDesc}/>
    <HelpNote>{c.notice}</HelpNote>
    {!can(READ) ? <p role="alert">{c.readDenied}</p>
      : closed ? <p role="alert">{c.closed}</p>
      : IS_MOCK ? <p role="status">{c.mock}</p>
      : <>
        {!can(VERIFY) && <p className="txt-caption text-muted-foreground">{c.readonly}</p>}
        <Ranges c={c} verify={can(VERIFY)}/>
      </>}
  </div>;
}

function Ranges({ c, verify }: { c: Copy; verify: boolean }) {
  const router = useRouter(), search = useSearchParams();
  const entityNo = search.get("entityNo")?.trim() || "";
  const periodCode = search.get("periodCode")?.trim() || undefined;
  const storeNo = search.get("storeNo")?.trim() || undefined;
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const [busy, setBusy] = useState(false);

  // 营业人行：提醒值、当期、供应商能力（能不能领号）
  const seller = useQuery({
    queryKey: ["e-invoice-seller", entityNo], enabled: !!entityNo,
    queryFn: async () => (await api.eInvoiceSellers({ keyword: entityNo, page: 1, size: 20 })).records.find((r) => r.entityNo === entityNo) ?? null,
  });
  const q = useQuery({
    queryKey: ["e-invoice-ranges", entityNo, periodCode, storeNo], enabled: !!entityNo,
    queryFn: () => api.eInvoiceRanges(entityNo, { periodCode, storeNo }),
  });
  // 各店余量只看当期：全部门店的当期号段
  const current = seller.data?.currentPeriod ?? undefined;
  const currentRanges = useQuery({
    queryKey: ["e-invoice-ranges", entityNo, current, "ALL"], enabled: !!entityNo && !!current,
    queryFn: () => api.eInvoiceRanges(entityNo, { periodCode: current }),
  });

  function filter(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const f = new FormData(e.currentTarget), v = (k: string) => String(f.get(k) ?? "").trim();
    const p = new URLSearchParams();
    if (v("entityNo")) p.set("entityNo", v("entityNo"));
    if (v("periodCode")) p.set("periodCode", v("periodCode"));
    if (v("storeNo")) p.set("storeNo", v("storeNo"));
    router.replace(`/e-invoices/ranges${p.size ? `?${p}` : ""}`);
  }

  async function run<T>(action: () => Promise<T>, done: (r: T) => string) {
    if (busy) return;
    setBusy(true); setMsg(null);
    try {
      const r = await action();
      setMsg({ ok: true, text: done(r) });
      void q.refetch(); void currentRanges.refetch(); void seller.refetch();
    } catch (e) { setMsg({ ok: false, text: errorText(e) }); }
    finally { setBusy(false); }
  }

  function fetchRange(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const store = String(new FormData(e.currentTarget).get("store") ?? "").trim();
    if (!store) { setMsg({ ok: false, text: c.fetchStoreRequired }); return; }
    void run(() => api.eInvoiceFetchRange(entityNo, store, periodCode), (g) => `${store}: ${c.fetched} ${g.track} ${g.startNo}–${g.endNo}`);
  }

  function assign(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const f = new FormData(e.currentTarget);
    const rangeNo = String(f.get("rangeNo") ?? ""), store = String(f.get("store") ?? "").trim();
    if (!rangeNo || !store) { setMsg({ ok: false, text: c.fetchStoreRequired }); return; }
    void run(() => api.eInvoiceAssignRangeStore(entityNo, rangeNo, store), (r) => `${r.rangeNo}: ${c.assigned} ${r.storeNo ?? store}`);
  }

  const low = seller.data?.rangeLowWater ?? 0;
  const summary = storeSummary(currentRanges.data ?? []);
  const unusedShared = (q.data ?? []).filter((r) => r.storeNo === SHARED && r.nextNo === r.startNo);
  // 现有号段没读到（还在读、读失败、当期没读到）时不许领：看不到已有的，就会多领一段
  const rangesKnown = q.isSuccess && seller.isSuccess && (!current || currentRanges.isSuccess);
  const canFetch = verify && !!seller.data?.capabilities?.includes("ALLOCATE_RANGE");

  const cols: Column<EInvoiceRange>[] = [
    { header: c.rangeNo, cell: (r) => r.rangeNo },
    { header: c.rangeStore, cell: (r) => r.storeNo === SHARED ? <span className="text-muted-foreground">{c.rangeShared}</span> : r.storeNo ?? "—" },
    { header: c.rangePeriod, cell: (r) => r.periodCode },
    { header: c.rangeTrack, cell: (r) => `${r.track} ${r.startNo}–${r.endNo}` },
    { header: c.rangeNext, numeric: true, cell: (r) => r.nextNo ?? "—" },
    { header: c.rangeRemaining, numeric: true, cell: (r) => r.remaining },
    { header: c.rangeOwner, cell: (r) => r.allocationOwner ? (c[`owner${r.allocationOwner}` as keyof Copy] ?? r.allocationOwner) : "—" },
    { header: c.rangeStatus, cell: (r) => r.status ?? "—" },
  ];

  return <section className="space-y-4">
    <form className="flex flex-wrap items-end gap-3" onSubmit={filter}>
      <label>{c.rangeEntity}<Input name="entityNo" defaultValue={entityNo} maxLength={64} required/></label>
      <label>{c.rangePeriod}<Input name="periodCode" defaultValue={periodCode} maxLength={5} pattern="\d{5}"/></label>
      <label>{c.rangeStoreFilter}<Input name="storeNo" defaultValue={storeNo} maxLength={32}/></label>
      <Button type="submit">{c.search}</Button>
    </form>
    {!entityNo ? <p className="txt-caption text-muted-foreground">{c.rangeEntityRequired}</p> : <>
      {seller.error && <ErrorState error={seller.error} onRetry={() => void seller.refetch()}/>}
      {seller.data && <p className="txt-caption text-muted-foreground">
        {seller.data.sellerName} · {seller.data.sellerTaxId} · {seller.data.gatewayCode}
        {seller.data.activeAccountNo ? ` · ${c.activeAccount} ${seller.data.activeAccountNo}` : ""}
      </p>}
      {current && <div className="space-y-1">
        <h2 className="txt-strong">{c.storeSummary}（{current} · {c.lowWaterNote} {low}）</h2>
        {currentRanges.error ? <ErrorState error={currentRanges.error} onRetry={() => void currentRanges.refetch()}/>
          : currentRanges.isPending ? <Skeleton className="h-6 w-1/2"/>
          : summary.stores.length === 0
          ? <p className="txt-caption text-muted-foreground">{c.storeSummaryEmpty}{summary.shared ? ` · ${c.rangeShared} ${summary.shared}` : ""}</p>
          : <ul className="flex flex-wrap gap-3">
            {summary.stores.map(([store, own]) => {
              const left = own + summary.shared;
              return <li key={store} className={left < low ? "text-destructive" : ""}>{store}: {left}
                <span className="txt-caption text-muted-foreground">（{own} + {c.rangeShared} {summary.shared}）</span></li>;
            })}
          </ul>}
      </div>}
      {msg && <p role={msg.ok ? "status" : "alert"} className={msg.ok ? "text-success-ink" : "text-destructive"}>{msg.text}</p>}
      {canFetch && <form className="flex flex-wrap items-end gap-3" onSubmit={fetchRange}>
        <label>{c.fetchStore}<Input name="store" defaultValue={storeNo} maxLength={32} required/></label>
        <Button type="submit" variant="outline" disabled={busy || !rangesKnown}>{c.fetchForStore}</Button>
      </form>}
      {verify && unusedShared.length > 0 && <form className="flex flex-wrap items-end gap-3" onSubmit={assign}>
        <label>{c.rangeNo}<Select name="rangeNo">
          {unusedShared.map((r) => <option key={r.rangeNo} value={r.rangeNo}>{r.rangeNo} · {r.periodCode} {r.track} {r.startNo}–{r.endNo}</option>)}
        </Select></label>
        <label>{c.assignTo}<Input name="store" maxLength={32} required/></label>
        <Button type="submit" variant="outline" disabled={busy}>{c.assign}</Button>
        <span className="txt-caption text-muted-foreground">{c.assignOnlyUnused}</span>
      </form>}
      <DataTable columns={cols} rows={q.data} loading={q.isPending} error={q.error} onRetry={() => q.refetch()} rowKey={(r) => r.rangeNo} empty={c.empty}/>
    </>}
  </section>;
}

/** 当期 ACTIVE 号段按店汇总：各店专用剩余，加主体共用剩余（每家店都能用）。 */
function storeSummary(ranges: EInvoiceRange[]): { shared: number; stores: [string, number][] } {
  let shared = 0;
  const own = new Map<string, number>();
  for (const r of ranges) {
    if (r.status && r.status !== "ACTIVE") continue;
    const store = r.storeNo ?? SHARED;
    if (store === SHARED) shared += r.remaining;
    else own.set(store, (own.get(store) ?? 0) + r.remaining);
  }
  return { shared, stores: [...own.entries()].sort(([a], [b]) => a.localeCompare(b)) };
}
