"use client";

// 代客下单的表单抽屉。字段多且嵌商品行，所以是抽屉不是弹窗。
//
// 本组件一直挂着，只用 open 控制显隐：关掉再打开，填到一半的内容还在。
//
// 请求号先存进浏览器再发：换一个号重发就是第二单，后端没有别的兜底，也没有按号查的接口。
// 结果不明时只能用原号原内容再提交。顾客手机号是个人信息，不存；刷新之后要重填一次。
import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { serverAnswered } from "@ai-shop/core/pending-command";
import { api } from "@/lib/api";
import type { ApiError } from "@/lib/api/error";
import { notify } from "@/lib/notify";
import { merchantSource, proxySkuSource } from "@/lib/option-sources";
import { useI18n } from "@/lib/i18n";
import { usePendingKey, useResendCommand } from "@/lib/pending-command";
import { fill } from "@/lib/use-copy";
import { money } from "@/lib/utils";
import { isCustomerPhone } from "@/lib/customer-phone";
import type { FulfillmentType } from "@/lib/types";
import { useFulfillmentTypeMap } from "@/components/status";
import { Drawer, FieldGrid } from "@/components/ui/drawer";
import { Button } from "@/components/ui/button";
import { Input, Select } from "@/components/ui/input";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { RemoteSelect } from "@/components/ui/remote-select";
import { Textarea } from "@/components/ui/textarea";
import type { OrdersCopy } from "./copy";

/** `price` 是选中那一刻的单价，只用来在底栏估个总价，不提交 */
interface Line { skuNo: string; qty: string; price: number }
const EMPTY_LINE: Line = { skuNo: "", qty: "1", price: 0 };

// ★ 状态词是 ACTIVE 不是 APPROVED —— 后者是进件申请单的词，商家档案上从来没有过，写错就是空下拉
const ACTIVE_MERCHANTS = merchantSource({ status: "ACTIVE" });

/**
 * 代客能选的履约方式：**到点自取那几种**（与后端 PROXY_FULFILLMENTS 同一份）。
 * 快递 / 自送 / 上门都要收货地址 —— 那是顾客的个人信息，客服也没法当面核对。
 */
const PROXY_FULFILLMENTS: FulfillmentType[] = ["STORE_PICKUP", "NEIGHBOR_PICKUP", "STORE_VERIFY"];

interface ProxyCommand {
  idempotencyKey: string;
  userNo?: string;
  merchantNo: string;
  fulfillType: FulfillmentType;
  payMode: "OFFLINE" | "ONLINE";
  reason: string;
  items: { skuNo: string; qty: number }[];
}

/** 处理中、服务器出错、依赖不可用：不知道下没下成 */
const UNKNOWN_CODES = [10410, 10500, 10503];

interface Props { c: OrdersCopy; open: boolean; limitText: string; onClose: () => void }

export function ProxyCreateDrawer(props: Props) {
  const storageKey = usePendingKey("proxy-order");
  return <ProxyForm key={storageKey} storageKey={storageKey} {...props} />;
}

function ProxyForm({ c, open, limitText, onClose, storageKey }: Props & { storageKey: string }) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const fulfillMap = useFulfillmentTypeMap();
  const [form, setForm] = useState({
    merchantNo: "", fulfillType: "STORE_PICKUP" as FulfillmentType,
    payMode: "OFFLINE" as "OFFLINE" | "ONLINE", reason: "",
  });
  const [lines, setLines] = useState<Line[]>([EMPTY_LINE]);
  /** 顾客：按手机后四位在人档里找。**先有人，才有单** */
  const [phoneTail, setPhoneTail] = useState("");
  const [picked, setPicked] = useState<{ personNo: string; phoneTail: string | null } | null>(null);
  /**
   * 完整手机号：**没装过 App 的人**走这条 —— 后端按这个号建账号（走登录那条建户路），
   * 他日后用同一个号登录就能看到这张单。人档里找得到人时不用它。
   */
  const [fullPhone, setFullPhone] = useState("");
  const { confirm, dialog } = useConfirm();

  // 与后端同一条规矩：手机尾号要恰好四位才查（三位能查出人是 mock 放宽出来的假象）
  const candidates = useQuery({
    queryKey: ["proxy-persons", phoneTail],
    queryFn: () => api.listOpsMembers({ phoneTail, size: 20 }),
    enabled: phoneTail.length === 4,
  });
  const person = useQuery({
    queryKey: ["proxy-person", picked?.personNo],
    queryFn: () => api.getOpsPerson(picked!.personNo),
    enabled: !!picked,
  });
  const customerUserNo = person.data?.userNo ?? "";
  /** 人档里找到人（且绑了账号），或者填了完整手机号 —— 两条路都能落到一个真实账号上 */
  const canSubmitCustomer = !!customerUserNo || isCustomerPhone(fullPhone);

  // 商品按所选商家过滤：跨商家下单会被拒，选项里干脆不给
  const skuSource = proxySkuSource(form.merchantNo, (n) => fill(c.stockLeft, { n }));

  const reset = () => {
    setForm({ merchantNo: "", fulfillType: "STORE_PICKUP", payMode: "OFFLINE", reason: "" });
    setLines([EMPTY_LINE]);
    setPhoneTail(""); setPicked(null); setFullPhone("");
  };

  const create = useResendCommand<ProxyCommand, Awaited<ReturnType<typeof api.createProxyOrder>>>(storageKey, {
    send: (command) => api.createProxyOrder({ ...command, phone: command.userNo ? undefined : fullPhone.trim() }),
    // 第一次发就有业务码：没下成。重发时不行 —— 每日额度在认号之前就判，原单可能已经成了
    rejected: (e, resent) => !resent && serverAnswered(e) && !UNKNOWN_CODES.includes((e as ApiError).code),
    onDone: (o) => {
      qc.invalidateQueries({ queryKey: ["orders"] });
      reset();
      onClose();
      notify.success(fill(c.toastProxyCreated, { no: o.orderNo }));
    },
  });
  const { pending } = create;
  /** 重发也被拒：后端说不清原单成没成，只能由人去订单列表核对 */
  const mustCheck = !!pending && serverAnswered(create.error) && !UNKNOWN_CODES.includes((create.error as ApiError).code);
  const submit = () => (pending ? create.resend() : create.submit(() => ({
    idempotencyKey: crypto.randomUUID(),
    userNo: customerUserNo || undefined,
    merchantNo: form.merchantNo, fulfillType: form.fulfillType, payMode: form.payMode, reason: form.reason,
    items: lines.filter((l) => l.skuNo).map((l) => ({ skuNo: l.skuNo, qty: Number(l.qty) })),
  })));

  const total = lines.reduce((s, l) => s + l.price * (Number(l.qty) || 0), 0);

  return (
    <Drawer
      open={open}
      onOpenChange={(o) => !o && onClose()}
      title={c.proxyCreateTitle}
      width="w-[720px]"
      footer={
        <>
          {!pending && <span className="me-auto self-center txt-body">{fill(c.proxyTotal, { amount: money(total) })}</span>}
          <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
          <Button loading={create.sending} disabled={pending ? !pending.userNo && !isCustomerPhone(fullPhone) : !canSubmitCustomer} onClick={submit}>
            {pending ? t("pending.resend") : c.btnProxyCreate}
          </Button>
        </>
      }
    >
      {create.notSaved && <Notice tone="danger" className="mb-4">{t("pending.notSaved")}</Notice>}
      {pending ? (
        <div className="space-y-4">
          <Notice tone="warning">
            <p>{t("pending.unknown")}</p>
            <p>{[pending.merchantNo, ...pending.items.map((x) => `${x.skuNo} × ${x.qty}`), pending.reason].join(" · ")}</p>
          </Notice>
          {!pending.userNo && (
            <div className="space-y-1">
              <Label htmlFor="px-resendphone" required>{c.fieldFullPhone}</Label>
              <Input id="px-resendphone" className="w-56" value={fullPhone} placeholder={c.fullPhonePlaceholder} maxLength={24}
                onChange={(e) => setFullPhone(e.target.value.replace(/[^\d+]/g, ""))} />
              <p className="txt-caption text-muted-foreground">{c.proxyResendPhoneHint}</p>
            </div>
          )}
          {mustCheck && (
            <Notice tone="warning">
              <p>{c.proxyMustCheck}</p>
              <Button className="mt-2" size="sm" variant="outline" onClick={() => void confirm({
                title: c.proxyDiscardTitle, desc: c.proxyDiscardDesc, danger: true, confirmText: c.proxyDiscard,
                action: async () => { create.clear(); },
              })}>{c.proxyDiscard}</Button>
            </Notice>
          )}
        </div>
      ) : (
      <div className="space-y-4">
        {/* 限额是这张表的边界条件，摆在最上面：放下面等于让人填完才知道自己超了 */}
        <p className="txt-caption text-muted-foreground">{limitText}</p>
        {/* 先有人，才有单：这一格空着的时候，下面的东西都没有意义 */}
        <div className="space-y-1">
          <Label htmlFor="px-phone" required>{c.fieldCustomer}</Label>
          <div className="flex items-center gap-2">
            <Input id="px-phone" className="w-40" value={phoneTail}
              placeholder={c.phoneTailPlaceholder} maxLength={4}
              onChange={(e) => { setPhoneTail(e.target.value.replace(/\D/g, "").slice(0, 4)); setPicked(null); }} />
            {picked ? (
              <span className="txt-body">
                {fill(c.customerPicked, { tail: picked.phoneTail ?? "—" })}
                {person.isLoading ? "" : customerUserNo ? "" : ` · ${c.customerNoAccount}`}
              </span>
            ) : (
              <span className="text-muted-foreground txt-caption">{c.customerPickHint}</span>
            )}
          </div>
          {phoneTail.length === 4 && !picked && (
            <div className="flex flex-wrap gap-2 pt-1">
              {candidates.data?.records.length
                ? candidates.data.records.map((m) => (
                  <Button key={m.memberNo} size="sm" variant="outline"
                    onClick={() => setPicked({ personNo: m.personNo, phoneTail: m.phoneTail })}>
                    {fill(c.customerCandidate, { tail: m.phoneTail ?? "—", entity: m.entityName })}
                  </Button>
                ))
                : <span className="text-muted-foreground txt-caption">{c.customerNotFound}</span>}
            </div>
          )}
          {/*
            * 人档里没有他、或者有但没绑账号 —— 两种情况的出路是同一条：
            * 填完整手机号，后端按它建号。**不是「不行」，是「这样就行」**
            */}
          {(customerUserNo === "" && (picked ? !person.isLoading : phoneTail.length === 4)) && (
            <div className="space-y-1 pt-2">
              <Label htmlFor="px-fullphone">{c.fieldFullPhone}</Label>
              <Input id="px-fullphone" className="w-56" value={fullPhone}
                placeholder={c.fullPhonePlaceholder} maxLength={24}
                onChange={(e) => setFullPhone(e.target.value.replace(/[^\d+]/g, ""))} />
              <p className="txt-caption text-muted-foreground">{c.fullPhoneHint}</p>
            </div>
          )}
        </div>

        <FieldGrid>
          <div className="space-y-1">
            <Label htmlFor="px-merchant" required>{c.fieldMerchant}</Label>
            <RemoteSelect id="px-merchant" className="w-full" source={ACTIVE_MERCHANTS} aria-label={c.fieldMerchant}
              value={form.merchantNo} placeholder={c.pickMerchant}
              onChange={(merchantNo) => { setForm((p) => ({ ...p, merchantNo })); setLines([EMPTY_LINE]); }} />
            <p className="txt-caption text-muted-foreground">{c.merchantHint}</p>
          </div>
          <div className="space-y-1">
            <Label htmlFor="px-fulfill" required>{c.fieldFulfill}</Label>
            {/* 只给到点自取：要送货得顾客自己下单，地址得他自己选 */}
            <Select id="px-fulfill" className="w-full" value={form.fulfillType}
              onChange={(e) => setForm((p) => ({ ...p, fulfillType: e.target.value as FulfillmentType }))}>
              {PROXY_FULFILLMENTS.map((k) => (
                <option key={k} value={k}>{fulfillMap[k]?.label ?? k}</option>
              ))}
            </Select>
            <p className="txt-caption text-muted-foreground">{c.fulfillProxyHint}</p>
          </div>
          <div className="space-y-1">
            <Label htmlFor="px-paymode" required>{c.fieldPayMode}</Label>
            <Select id="px-paymode" className="w-full" value={form.payMode}
              onChange={(e) => setForm((p) => ({ ...p, payMode: e.target.value as "OFFLINE" | "ONLINE" }))}>
              <option value="OFFLINE">{c.payModeOffline}</option>
              <option value="ONLINE">{c.payModeOnline}</option>
            </Select>
            <p className="txt-caption text-muted-foreground">
              {form.payMode === "OFFLINE" ? c.payModeOfflineHint : c.payModeOnlineHint}
            </p>
          </div>
        </FieldGrid>

        <div className="space-y-2">
          <Label required>{c.fieldItems}</Label>
          {lines.map((l, i) => (
            <div key={i} className="flex items-center gap-2">
              <RemoteSelect className="min-w-0 flex-1" source={skuSource} disabled={!form.merchantNo} value={l.skuNo}
                aria-label={c.fieldItems} placeholder={form.merchantNo ? c.pickSku : c.pickMerchantFirst}
                onChange={(skuNo, sku) => setLines((p) => p.map((x, j) => (j === i ? { ...x, skuNo, price: sku?.prices.CN ?? 0 } : x)))} />
              <Input className="w-24" value={l.qty} aria-label={c.fieldQty}
                onChange={(e) => setLines((p) => p.map((x, j) => (j === i ? { ...x, qty: e.target.value } : x)))} />
              <Button size="sm" variant="ghost" disabled={lines.length === 1}
                onClick={() => setLines((p) => p.filter((_, j) => j !== i))}>
                {c.btnRemoveLine}
              </Button>
            </div>
          ))}
          <Button size="sm" variant="outline" disabled={!form.merchantNo}
            onClick={() => setLines((p) => [...p, EMPTY_LINE])}>
            {c.btnAddLine}
          </Button>
        </div>

        <div className="space-y-1">
          <Label htmlFor="px-reason" required>{c.fieldProxyReason}</Label>
          <Textarea id="px-reason" value={form.reason}
            onChange={(v) => setForm((p) => ({ ...p, reason: v }))} placeholder={c.proxyReasonPlaceholder} rows={2} />
          <p className="txt-caption text-muted-foreground">{c.proxyReasonHint}</p>
        </div>
      </div>
      )}
      {dialog}
    </Drawer>
  );
}
