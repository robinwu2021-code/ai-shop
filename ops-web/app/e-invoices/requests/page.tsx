"use client";

// 运营端 · 电子发票 · 开通代办（台湾发票 P1 S14，I-O3）。店长在 Pocket 选「请平台代办」后进队列：
// 认领 → 代建开票通道账户 → 代录厂商凭据并核验（启用即完成）；资料不全就驳回并写明原因。
// 凭据只在提交时随请求体发出，本页不留存、不回显：提交后立刻清空表单。
import { Suspense, useState, type FormEvent } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import { useQuery } from "@tanstack/react-query";
import { api, IS_MOCK } from "@/lib/api";
import { wallDateTime } from "@ai-shop/core/datetime";
import type {
  EInvoiceChannelAccounts, EInvoiceChannelRequest, EInvoiceChannelRequestStatus,
} from "@/lib/api/invoice-types";
import { useCan } from "@/lib/use-can";
import { useServerMenu, isPointUnimplemented } from "@/lib/stores/server-menu";
import { useCopy } from "@/lib/use-copy";
import { TabHeader } from "@/components/ui/tab-header";
import { Button } from "@/components/ui/button";
import { Input, Select } from "@/components/ui/input";
import { HelpNote } from "@/components/ui/help-note";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Pagination } from "@/components/ui/misc";
import { E_INVOICE_COPY } from "../copy";

const READ = "finance:invoice:read", VERIFY = "finance:invoice:verify", CREDENTIAL = "finance:invoice:credential";
const STATUSES: EInvoiceChannelRequestStatus[] = ["SUBMITTED", "PROCESSING", "DONE", "REJECTED", "CANCELLED"];
type Copy = typeof E_INVOICE_COPY.zh;
type Msg = { ok: boolean; text: string } | null;
const errorText = (e: unknown) => (e instanceof Error ? e.message : String(e));
const isOpen = (r: EInvoiceChannelRequest) => r.status === "SUBMITTED" || r.status === "PROCESSING";
const statusLabel = (c: Copy, s: string) => (c[`reqStatus${s}` as keyof Copy] as string | undefined) ?? s;

export default function EInvoiceRequestsPage() {
  return <Suspense fallback={null}><RequestsInner/></Suspense>;
}

function RequestsInner() {
  const c = useCopy(E_INVOICE_COPY), can = useCan();
  const closed = useServerMenu((s) => isPointUnimplemented(s.byHref, "/e-invoices"));
  return <div className="space-y-4">
    <TabHeader tabs={[{ key: "requests", label: c.reqTitle }]} value="requests" onChange={() => undefined} desc={c.reqDesc}/>
    <HelpNote>{c.notice}</HelpNote>
    {!can(READ) ? <p role="alert">{c.readDenied}</p>
      : closed ? <p role="alert">{c.closed}</p>
      : IS_MOCK ? <p role="status">{c.mock}</p>
      : <>
        {!can(VERIFY) && <p className="txt-caption text-muted-foreground">{c.readonly}</p>}
        <Requests c={c} verify={can(VERIFY)} credential={can(CREDENTIAL)}/>
      </>}
  </div>;
}

function Requests({ c, verify, credential }: { c: Copy; verify: boolean; credential: boolean }) {
  const router = useRouter(), search = useSearchParams();
  const statusParam = search.get("status")?.trim() || "";
  const status = (STATUSES as string[]).includes(statusParam) ? statusParam as EInvoiceChannelRequestStatus : undefined;
  const entityNo = search.get("entityNo")?.trim() || undefined;
  const page = Math.max(1, Number(search.get("page")) || 1);
  const [selected, setSelected] = useState<string | null>(null);
  const [msg, setMsg] = useState<Msg>(null);
  const [busy, setBusy] = useState(false);
  const [size, setSize] = useState(20);

  const q = useQuery({
    queryKey: ["e-invoice-channel-requests", status, entityNo, page, size],
    queryFn: () => api.eInvoiceChannelRequests({ status, entityNo, page, size }),
  });
  const rows = q.data?.records ?? [];
  const current = rows.find((r) => r.requestNo === selected) ?? null;

  function goPage(n: number) {
    const p = new URLSearchParams(search.toString());
    p.set("page", String(n));
    router.replace(`/e-invoices/requests?${p}`);
  }

  function filter(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const f = new FormData(e.currentTarget), v = (k: string) => String(f.get(k) ?? "").trim();
    const p = new URLSearchParams();
    if (v("status")) p.set("status", v("status"));
    if (v("entityNo")) p.set("entityNo", v("entityNo"));
    router.replace(`/e-invoices/requests${p.size ? `?${p}` : ""}`);
  }

  async function run<T>(action: () => Promise<T>, done: (r: T) => string) {
    if (busy) return false;
    setBusy(true); setMsg(null);
    try {
      const r = await action();
      setMsg({ ok: true, text: done(r) });
      void q.refetch();
      return true;
    } catch (e) { setMsg({ ok: false, text: errorText(e) }); return false; }
    finally { setBusy(false); }
  }

  const cols: Column<EInvoiceChannelRequest>[] = [
    { header: c.reqNo, cell: (r) => r.requestNo },
    { header: c.reqStatus, cell: (r) => <span className={isOpen(r) ? "txt-strong" : "text-muted-foreground"}>{statusLabel(c, r.status)}</span> },
    { header: c.reqEntity, cell: (r) => r.entityNo },
    { header: c.reqStore, cell: (r) => <>{r.storeNo}{r.relatedStores?.length
      ? <span className="block txt-caption text-muted-foreground">{c.reqAlsoFrom}：{r.relatedStores.join("、")}</span> : null}</> },
    { header: c.reqChannel, cell: (r) => r.channelCode },
    { header: c.reqContact, cell: (r) => [r.contactName, r.contactPhone].filter(Boolean).join(" · ") || "—" },
    { header: c.reqHandler, cell: (r) => r.handlerNo ?? "—" },
    { header: c.reqCreatedAt, cell: (r) => r.createdAt == null ? "—" : wallDateTime(r.createdAt) },
    { header: "", cell: (r) => <div className="flex gap-2">
      {verify && r.status === "SUBMITTED" && <Button size="sm" variant="outline" disabled={busy}
        onClick={() => void run(() => api.eInvoiceClaimChannelRequest(r.requestNo), (x) => { setSelected(x.requestNo); return `${x.requestNo}: ${c.reqClaimed}`; })}>{c.reqClaim}</Button>}
      {isOpen(r) && <Button size="sm" variant="ghost" onClick={() => { setSelected(r.requestNo); setMsg(null); }}>{c.reqOpen}</Button>}
    </div> },
  ];

  return <section className="space-y-4">
    <form className="flex flex-wrap items-end gap-3" onSubmit={filter}>
      <label>{c.reqStatus}<Select name="status" defaultValue={status ?? ""}>
        <option value="">{c.reqStatusAll}</option>
        {STATUSES.map((s) => <option key={s} value={s}>{statusLabel(c, s)}</option>)}
      </Select></label>
      <label>{c.reqEntity}<Input name="entityNo" defaultValue={entityNo} maxLength={64}/></label>
      <Button type="submit">{c.search}</Button>
    </form>
    {msg && <p role={msg.ok ? "status" : "alert"} className={msg.ok ? "text-success-ink" : "text-destructive"}>{msg.text}</p>}
    <DataTable columns={cols} rows={q.data ? rows : undefined} loading={q.isPending} error={q.error} onRetry={() => q.refetch()}
      rowKey={(r) => r.requestNo} empty={c.empty}/>
    {q.data && <Pagination page={page} size={size} total={q.data.total} onPage={goPage} onSize={(n) => { setSize(n); goPage(1); }}/>}
    {current && <Handling key={current.requestNo} c={c} request={current} verify={verify} credential={credential}
      busy={busy} run={run} onClose={() => setSelected(null)}/>}
  </section>;
}

function Handling({ c, request, verify, credential, busy, run, onClose }: {
  c: Copy; request: EInvoiceChannelRequest; verify: boolean; credential: boolean; busy: boolean;
  run: <T>(action: () => Promise<T>, done: (r: T) => string) => Promise<boolean>; onClose: () => void;
}) {
  const accounts = useQuery({
    queryKey: ["e-invoice-channel-accounts", request.entityNo],
    queryFn: () => api.eInvoiceChannelAccounts(request.entityNo),
  });
  const data: EInvoiceChannelAccounts | undefined = accounts.data;
  // 账户与版本号没取到之前不能提交：拿缺省的 0 当版本号，会把「没读到」当成「还没启用过」
  const ready = accounts.isSuccess && !accounts.isFetching;
  // 只认本申请税制的那条线路；没有就是还没启用过（版本从 0 起），不能拿别的税制的版本号顶替
  const route = data?.routes.find((r) => r.regimeCode === request.regimeCode);
  const pending = (data?.accounts ?? []).filter((a) => a.status !== "ACTIVE");
  const usable = (data?.accounts ?? []).filter((a) => a.status === "ACTIVE" && a.accountNo !== route?.activeAccountNo);
  const after = <T,>(action: () => Promise<T>, done: (r: T) => string) =>
    run(action, done).then((ok) => { if (ok) void accounts.refetch(); return ok; });

  function reject(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const reason = String(new FormData(e.currentTarget).get("reason") ?? "").trim();
    if (!reason) return;
    void after(() => api.eInvoiceRejectChannelRequest(request.requestNo, reason), (r) => `${r.requestNo}: ${c.reqRejected}`)
      .then((ok) => { if (ok) onClose(); });
  }

  function create(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const accountCode = String(new FormData(e.currentTarget).get("accountCode") ?? "").trim() || undefined;
    void after(() => api.eInvoiceCreateChannelAccount({
      entityNo: request.entityNo, regimeCode: request.regimeCode, channelCode: request.channelCode, accountCode, requestNo: request.requestNo,
    }), (a) => `${c.accountCreated} ${a.accountNo}`);
  }

  function submitCredentials(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const form = e.currentTarget, f = new FormData(form), v = (k: string) => String(f.get(k) ?? "").trim();
    const accountNo = v("accountNo");
    const cmd = {
      entityNo: request.entityNo, user: v("user"), password: String(f.get("password") ?? ""),
      qrAesKeyHex: v("qrAesKeyHex") || undefined, rangeNo: v("rangeNo"),
      expectedRouteVersion: route?.routeVersion ?? 0,
    };
    form.reset();
    void after(() => api.eInvoiceSubmitChannelCredentials(accountNo, cmd), (r) => `${r.activeAccountNo}: ${c.credDone}`);
  }

  function activate(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const f = new FormData(e.currentTarget), v = (k: string) => String(f.get(k) ?? "").trim();
    void after(() => api.eInvoiceActivateChannelAccount({
      entityNo: request.entityNo, accountNo: v("accountNo"), rangeNo: v("rangeNo"), expectedRouteVersion: route?.routeVersion ?? 0,
    }), (r) => `${r.activeAccountNo}: ${c.activated}`);
  }

  const accountCols: Column<EInvoiceChannelAccounts["accounts"][number]>[] = [
    { header: c.reqAccount, cell: (a) => a.accountNo },
    { header: c.reqChannel, cell: (a) => a.channelCode },
    { header: c.accountStatus, cell: (a) => a.accountNo === route?.activeAccountNo ? <span className="txt-strong">{c.accountInUse}</span> : a.status },
    { header: c.accountTaxId, cell: (a) => a.sellerTaxId ?? "—" },
  ];

  return <section className="space-y-4 rounded-card border p-4" aria-label={c.reqHandling}>
    <div className="flex flex-wrap items-center justify-between gap-2">
      <h2 className="txt-strong">{c.reqHandling} · {request.requestNo}（{request.entityNo} / {request.storeNo} · {request.channelCode}）</h2>
      <Button size="sm" variant="ghost" onClick={onClose}>{c.reqClose}</Button>
    </div>
    {request.note && <p className="txt-caption text-muted-foreground">{c.reqNote}：{request.note}</p>}

    <div className="space-y-2">
      <h3 className="txt-strong">{c.accountsTitle}</h3>
      <DataTable columns={accountCols} rows={data?.accounts} loading={accounts.isPending} error={accounts.error}
        onRetry={() => accounts.refetch()} rowKey={(a) => a.accountNo} empty={c.accountsEmpty}/>
      {ready && !route && <p className="txt-caption text-muted-foreground">{c.routeNone}</p>}
    </div>

    {verify && <form className="flex flex-wrap items-end gap-3" onSubmit={create}>
      <label>{c.accountCode}<Input name="accountCode" maxLength={64}/></label>
      <Button type="submit" variant="outline" disabled={busy || !ready}>{c.createAccount}</Button>
    </form>}

    {pending.length > 0 && (credential
      ? <form className="space-y-2" onSubmit={submitCredentials} autoComplete="off">
        <h3 className="txt-strong">{c.credTitle}</h3>
        <p className="txt-caption text-muted-foreground">{c.credHint}</p>
        <div className="flex flex-wrap items-end gap-3">
          <label>{c.credAccount}<Select name="accountNo">
            {pending.map((a) => <option key={a.accountNo} value={a.accountNo}>{a.accountNo} · {a.channelCode}</option>)}
          </Select></label>
          <label>{c.credUser}<Input name="user" maxLength={128} required autoComplete="off"/></label>
          <label>{c.credPassword}<Input name="password" type="password" maxLength={256} required autoComplete="new-password"/></label>
          <label>{c.credQrKey}<Input name="qrAesKeyHex" maxLength={64} pattern="[0-9A-Fa-f]{32}" autoComplete="off"/></label>
          <label>{c.credRange}<Input name="rangeNo" maxLength={32} required/></label>
          <Button type="submit" disabled={busy || !ready}>{c.credSubmit}</Button>
        </div>
      </form>
      : <p className="txt-caption text-muted-foreground">{c.credDenied}</p>)}

    {verify && usable.length > 0 && <form className="flex flex-wrap items-end gap-3" onSubmit={activate}>
      <label>{c.credAccount}<Select name="accountNo">
        {usable.map((a) => <option key={a.accountNo} value={a.accountNo}>{a.accountNo} · {a.channelCode}</option>)}
      </Select></label>
      <label>{c.activateRange}<Input name="rangeNo" maxLength={32} required/></label>
      <Button type="submit" variant="outline" disabled={busy || !ready}>{c.activate}</Button>
    </form>}

    {verify && <form className="flex flex-wrap items-end gap-3" onSubmit={reject}>
      <label className="min-w-[320px] flex-1">{c.reqRejectReason}<Input name="reason" maxLength={500} required/></label>
      <Button type="submit" variant="destructive" disabled={busy}>{c.reqReject}</Button>
    </form>}
  </section>;
}
