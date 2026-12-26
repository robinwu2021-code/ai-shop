"use client";

// 代客线下购买：报价 → 下单 → 发付款指引。买方是门店（STORE），发起人是当前运营 ——
// 后端从可信会话取运营身份，页面不传任何 actor 字段。
//
// 报价由服务器冻结（15 分钟有效），金额以报价回执为准；这里不做任何前端算价。
// 下单请求号先存进浏览器再发，结果没弄清之前一直用它；刷新后按报价号查订单，查不到再用原报价、原号提交。
// 收货地址（姓名、电话、住址）是个人信息，不存：刷新后要重提的话，由运营再填一次。
import * as React from "react";
import { useSearchParams } from "next/navigation";
import { useMutation, useQuery } from "@tanstack/react-query";
import { REJECTED_CODES, rejectedWith } from "@ai-shop/core/pending-command";
import {useFinancialLock} from "@/components/offline/financial-lock";
import { api } from "@/lib/api";
import { describeError } from "@/lib/commerce-reason";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { usePendingCommand, usePendingKey } from "@/lib/pending-command";
import { fill } from "@/lib/use-copy";
import type { MallOfflineInstructionsView, MallOrderView, MallQuoteComponent, MallQuoteView, MallShippingAddress } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Field, FieldGrid } from "@/components/ui/drawer";
import { HelpNote } from "@/components/ui/help-note";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { Money, StoreBar, fmtAt, newOpNo, showErr, type MallCopy } from "./shared";
import { OrderDrawer } from "./order-drawer";

interface PendingPlacement {
  storeNo: string; quoteNo: string; idempotencyKey: string;
  /** 含硬件，重提时要带收货地址 */
  needsAddress: boolean;
  /** 服务端回过明确的拒绝：再查不到订单就可以清掉重来 */
  refused?: boolean;
}
type Props = { c: MallCopy; canReadSubscription: boolean };

export function AssistedTab(props: Props) {
  const storageKey = usePendingKey("mall-assisted");
  return <AssistedForm key={storageKey} storageKey={storageKey} {...props} />;
}

function AssistedForm({ c, canReadSubscription, storageKey }: Props & { storageKey: string }) {
  const { t } = useI18n();
  const [pending, command] = usePendingCommand<PendingPlacement>(storageKey);
  const [notSaved, setNotSaved] = React.useState(false);
  const catalog = useQuery({ queryKey: ["mall-catalog"], queryFn: () => api.mallCatalog() });
  const sp = useSearchParams();
  const [storeNo, setStoreNo] = React.useState(() => pending?.storeNo ?? sp.get("store") ?? "");
  const context = useQuery({ queryKey: ["mall-subscription", storeNo], queryFn: () => api.mallSubscription(storeNo), enabled: !!storeNo && canReadSubscription });
  const [address, setAddress] = React.useState<MallShippingAddress>({ recipient: "", phone: "", countryCode: "", region: "", city: "", addressLine: "", postalCode: "" });
  const [frozenAddress, setFrozenAddress] = React.useState<MallShippingAddress | null>(null);
  const [currency, setCurrency] = React.useState("TWD");
  const [method,setMethod] = React.useState<"BANK_TRANSFER" | "SALES_COLLECTION">("SALES_COLLECTION");
  const [sku, setSku] = React.useState("");
  const [qty, setQty] = React.useState("1");
  const [quote, setQuote] = React.useState<MallQuoteView | null>(null);
  const [order, setOrder] = React.useState<MallOrderView | null>(null);
  const [ins, setIns] = React.useState<MallOfflineInstructionsView | null>(null);
  const [absent,setAbsent]=React.useState(false);
  const [checking,setChecking]=React.useState(false);
  const [lookupError,setLookupError]=React.useState(false);
  const [open, setOpen] = React.useState<string | null>(null);

  React.useEffect(() => {
    if (context.data?.currency) { setCurrency(context.data.currency); setSku(""); }
  }, [context.data?.currency]);
  const currentPlan = catalog.data?.planVersions?.find((v) => v.draft?.planVersionNo === context.data?.currentPlanVersionNo)?.draft;
  // 只列**当前在售且已发布**的版本 —— 草稿、停售报出来就是假价
  const sellable = (catalog.data?.skuDefinitions ?? []).filter((d) => d.saleStatus === "ON_SALE" && d.currentVersionNo)
    .map((d) => ({ def: d, v: catalog.data!.skuVersions!.find((x) => x.draft?.skuVersionNo === d.currentVersionNo) }))
    .filter((x) => x.v?.status === "PUBLISHED" && x.v.draft?.price?.currency === currency
      && (!context.data?.businessTypeCode || x.v.draft?.allowedBusinessTypes?.includes(context.data.businessTypeCode)));

  const reset = () => { setQuote(null); setOrder(null); setIns(null); setOpen(null); setFrozenAddress(null); place.reset(); doQuote.reset(); };
  const doQuote = useMutation({
    mutationFn: () => api.offlineAssistedQuote(storeNo, { lines: [{ skuVersionNo: sku, quantity: Number(qty) }], currency, collectionMethod:method }),
    onSuccess: (q) => { setQuote(q); setOrder(null); setIns(null); setFrozenAddress(null); place.reset(); },
  });
  const place = useMutation({
    mutationFn: ({ sent, address }: { sent: PendingPlacement; address: MallShippingAddress | null }) =>
      api.offlineAssistedPlace(sent.storeNo, { quoteNo: sent.quoteNo, idempotencyKey: sent.idempotencyKey, shippingAddress: address }),
    onError: async (err, { sent }) => {
      if (!rejectedWith(REJECTED_CODES)(err)) return;
      // 同号改了地址也会被拒，而那时原单已经成了：查过没有才清
      const refused = { ...sent, refused: true };
      command.replace(refused);
      await find(refused);
    },
    onSuccess: (o) => { command.clear(); setAbsent(false); setOrder(o); notify.success(fill(c.toastPlaced, { no: o.orderNo ?? "" })); },
  });
  function submit(address: MallShippingAddress | null) {
    setNotSaved(false); setAbsent(false);
    let sent: PendingPlacement;
    try {
      const mine = pending?.idempotencyKey;
      const saved = command.restore();
      // 另一个标签页下过、还没弄清的那一单：先处理它
      if (saved && saved.idempotencyKey !== mine) { setStoreNo(saved.storeNo); setQuote(null); setFrozenAddress(null); return; }
      sent = command.begin(() => ({ storeNo, quoteNo: quote!.quoteNo!, idempotencyKey: newOpNo("IDEM"), needsAddress: !!address }));
    } catch { setNotSaved(true); return; }
    setFrozenAddress(address);
    place.mutate({ sent, address });
  }
  const issue = useMutation({
    mutationFn: () => api.issueOfflineInstructions(storeNo, order!.orderNo!),
    onSuccess: (i) => { setIns(i); notify.success(c.toastIssued); },
  });

  // 请求号已经存下，离开再进来还能接着查，所以只在请求进行中锁住
  useFinancialLock("mall-assisted",place.isPending);
  const locked=!!pending||checking||doQuote.isPending||place.isPending||issue.isPending;
  async function find(target: PendingPlacement) {
    setChecking(true);setLookupError(false);
    try{
      // Read through every page; a partial first page cannot prove absence.
      let afterOrderNo:string|undefined;
      let found: MallOrderView|undefined;
      do {
        const rows=await api.mallOrders(target.storeNo,{afterOrderNo,limit:100});
        for(const row of rows){
          if(!row.order?.orderNo)throw new Error("INCOMPLETE_LOOKUP");
          const detail=await api.mallOrder(target.storeNo,row.order.orderNo);
          if(detail.quote?.quoteNo===target.quoteNo){found=row.order;break;}
        }
        if(found||rows.length<100){afterOrderNo=undefined;break;}
        const next=rows.at(-1)?.order?.orderNo;
        if(!next||next===afterOrderNo)throw new Error("INCOMPLETE_LOOKUP");
        afterOrderNo=next;
      }while(afterOrderNo);
      if(found){setOrder(found);command.clear();setAbsent(false);}
      else if(target.refused){command.clear();setFrozenAddress(null);setAbsent(false);}
      else setAbsent(true);
    }catch{setLookupError(true);}finally{setChecking(false);}
  }

  const hasHardware = (quote?.components ?? []).some((x) => x.kind === "HARDWARE");
  const addressReady = [address.recipient, address.phone, address.countryCode, address.addressLine].every((v) => v?.trim());
  const addressFields = [
    ["recipient", c.shippingRecipient, true], ["phone", c.shippingPhone, true], ["countryCode", c.shippingCountry, true],
    ["region", c.shippingRegion, false], ["city", c.shippingCity, false], ["addressLine", c.shippingAddress, true], ["postalCode", c.shippingPostal, false],
  ] as const;
  const typedAddress = () => Object.fromEntries(Object.entries(address).map(([k, v]) => [k, v?.trim() ?? ""])) as unknown as MallShippingAddress;
  const shippingFields = (
    <div className="grid gap-3 md:grid-cols-2">
      {addressFields.map(([key, label, required]) => <div key={key} className="space-y-1">
        <Label htmlFor={`as-${key}`} required={required}>{label}</Label>
        <Input id={`as-${key}`} value={address[key] ?? ""} disabled={!!frozenAddress} maxLength={key === "countryCode" ? 8 : key === "addressLine" ? 512 : 128}
          onChange={(e) => setAddress((a) => ({ ...a, [key]: e.target.value }))} />
      </div>)}
    </div>
  );
  const compColumns: Column<MallQuoteComponent>[] = [
    { header: c.colKind, cell: (x) => x.kind },
    { header: c.colQty, numeric: true, cell: (x) => x.quantity },
    { header: c.colCycle, numeric: true, cell: (x) => (x.cycleDays ? fill(c.daysN, { n: x.cycleDays }) : "—") },
    { header: c.colDeal, numeric: true, cell: (x) => <Money m={x.dealAmount} /> },
  ];

  return (
    <div className="space-y-4">
      <HelpNote>{c.assistedHelp}</HelpNote>
      <fieldset className="space-y-4 min-w-0" disabled={doQuote.isPending || place.isPending || issue.isPending}>
      <fieldset disabled={locked}><StoreBar c={c} id="assist-store" value={storeNo} onSubmit={(v) => { setStoreNo(v); setSku(""); reset(); }} /></fieldset>
      {!storeNo ? <p className="txt-caption text-muted-foreground">{c.storeFirst}</p> : (
        <div className="space-y-4">
          {canReadSubscription ? (
            context.error ? <DataTable columns={[]} rows={undefined} error={showErr(context.error)} onRetry={() => context.refetch()} rowKey={() => ""} empty={c.storeFirst} /> :
            <FieldGrid>
              <Field label={c.assistedBusinessType}>{context.data?.businessTypeCode ?? "—"}</Field>
              <Field label={c.assistedCurrentPlan}>{currentPlan?.displayName ?? context.data?.currentPlanVersionNo ?? "—"}</Field>
              <Field label={c.fieldCurrency}>{context.data?.currency ?? "—"}</Field>
            </FieldGrid>
          ) : <Notice tone="muted">{c.assistedContextUnavailable}</Notice>}
          {catalog.error && <DataTable columns={[]} rows={undefined} error={showErr(catalog.error)} onRetry={() => catalog.refetch()} rowKey={() => ""} empty={c.noSellable} />}
          <div className="space-y-1">
            <Label htmlFor="as-method">{c.fieldCollectionMethod}</Label>
            <Select id="as-method" value={method} onChange={e=>{setMethod(e.target.value as typeof method);reset();}}>
              <option value="SALES_COLLECTION">{c.methodSales}</option><option value="BANK_TRANSFER">{c.methodBank}</option>
            </Select>
          </div>
          <div className="grid gap-3 md:grid-cols-4">
            <div className="space-y-1">
              <Label htmlFor="as-cur">{c.fieldCurrency}</Label>
              <Select id="as-cur" className="w-full" value={currency} disabled={canReadSubscription || locked} onChange={(e) => { setCurrency(e.target.value); setSku(""); reset(); }}>
                {[...new Set([context.data?.currency, "TWD", "CNY"].filter((x): x is string => !!x))].map((x) => <option key={x} value={x}>{x}</option>)}
              </Select>
            </div>
            <div className="space-y-1 md:col-span-2">
              <Label htmlFor="as-sku" required>{c.fieldSku}</Label>
              <Select id="as-sku" disabled={locked} className="w-full" value={sku} onChange={(e) => { setSku(e.target.value); reset(); }}>
                <option value="">{sellable.length ? c.pickSku : c.noSellable}</option>
                {sellable.map(({ def, v }) => (
                  <option key={def.skuNo} value={v!.draft!.skuVersionNo}>{def.title} · {v!.draft!.skuVersionNo}</option>
                ))}
              </Select>
            </div>
            <div className="space-y-1">
              <Label htmlFor="as-qty" required>{c.colQty}</Label>
              <Input id="as-qty" disabled={locked} inputMode="numeric" value={qty} onChange={(e) => { setQty(e.target.value); reset(); }} />
            </div>
          </div>
          <Button disabled={locked || !sku || !Number.isInteger(Number(qty)) || Number(qty) < 1 || (canReadSubscription && (!context.data?.currency || context.isFetching))} loading={doQuote.isPending} onClick={() => doQuote.mutate()}>{c.btnQuote}</Button>
          {!!doQuote.error && <Notice tone="danger">{describeError(doQuote.error)}</Notice>}

          {notSaved && <Notice tone="danger">{t("pending.notSaved")}</Notice>}
          {pending && !place.isPending && <Notice tone="warning">
            <p>{c.reviewUnknown}</p><p>{pending.storeNo} · {pending.quoteNo} · {pending.idempotencyKey}</p>
            <Button disabled={checking || place.isPending} onClick={() => void find(pending)}>{c.reviewLookup}</Button>
            {absent && pending.needsAddress && !frozenAddress && <div className="my-3 space-y-2"><p>{c.assistedRefillAddress}</p>{shippingFields}</div>}
            {absent && <Button disabled={checking || place.isPending || (pending.needsAddress && !frozenAddress && !addressReady)}
              onClick={() => submit(pending.needsAddress ? frozenAddress ?? typedAddress() : null)}>{c.reviewRetry}</Button>}
            {lookupError && <p role="alert">{c.reviewUnknown}</p>}
          </Notice>}
          {quote && (
            <div className="space-y-3 rounded-card border border-border p-4">
              <FieldGrid>
                <Field label={c.colQuoteNo}><code className="txt-caption">{quote.quoteNo}</code></Field>
                <Field label={c.colExpires}>{fmtAt(quote.expiresAt)}</Field>
                <Field label={c.colTotal}><Money m={quote.total} /></Field>
                <Field label={c.colPayable}><Money m={quote.payable} /></Field>
              </FieldGrid>
              <DataTable columns={compColumns} rows={quote.components} error={showErr(doQuote.error)} onRetry={() => doQuote.mutate()} rowKey={(x) => x.componentNo ?? ""} empty={c.componentsEmpty} />
              {hasHardware && <section className="space-y-2">
                <h3 className="txt-strong">{c.assistedShipping}</h3>
                {shippingFields}
                {frozenAddress && <Notice tone="muted">{c.assistedAddressFrozen}</Notice>}
              </section>}
              {place.error && <Notice tone="danger">{describeError(place.error)}</Notice>}
              {!order && <Button disabled={locked || (hasHardware && !addressReady)} loading={place.isPending}
                onClick={() => submit(hasHardware ? frozenAddress ?? typedAddress() : null)}>{c.btnPlace}</Button>}
            </div>
          )}

          {order && (
            <div className="space-y-3 rounded-card border border-border p-4">
              <FieldGrid>
                <Field label={c.colOrderNo}><code className="txt-caption">{order.orderNo}</code></Field>
                <Field label={c.colOrderStatus}>{order.status}</Field>
                <Field label={c.colPayable}><Money m={order.payable} /></Field>
                <Field label={c.colCreatedAt}>{fmtAt(order.createdAt)}</Field>
              </FieldGrid>
              {!ins ? <Button loading={issue.isPending} onClick={() => issue.mutate()}>{c.btnIssue}</Button> : (
                <>
                  <Notice tone="info">{ins.collectionMethod === "SALES_COLLECTION" ? c.salesInstructionsIssued : c.instructionsIssued}</Notice>
                  <FieldGrid>
                    <Field label={c.colPayable}><Money m={ins.payable} /></Field>
                    <Field label={c.colDueAt}>{fmtAt(ins.paymentDueAt)}</Field>
                    <Field label={c.colProfile}>{`${ins.profileNo} · v${ins.profileVersion}`}</Field>
                    <Field label={c.colInstructions}>{Object.entries(ins.instructions).filter(([key])=>key!=="collectionMethod").map(([k, v]) => `${k}: ${v}`).join(" · ")}</Field>
                  </FieldGrid>
                </>
              )}
              <Button variant="outline" onClick={() => setOpen(order.orderNo!)}>{c.btnDetail}</Button>
            </div>
          )}
        </div>
      )}
      </fieldset>
      {storeNo && <OrderDrawer c={c} storeNo={storeNo} orderNo={open} onClose={() => setOpen(null)} />}
    </div>
  );
}
