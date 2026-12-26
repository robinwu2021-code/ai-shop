"use client";

// 代客下单的表单抽屉。字段多且嵌商品行，所以是抽屉不是弹窗。
//
// ⚠️ **本组件要一直挂着，只用 open 控制显隐**：幂等键与已填内容都存在这里，
// 提交超时后关掉再打开还是同一把钥匙 —— 重挂会换钥匙，同一单就可能下两次。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { useI18n } from "@/lib/i18n";
import { fill } from "@/lib/use-copy";
import { money } from "@/lib/utils";
import { isCustomerPhone } from "@/lib/customer-phone";
import type { FulfillmentType } from "@/lib/types";
import { useFulfillmentTypeMap } from "@/components/status";
import { Drawer, FieldGrid } from "@/components/ui/drawer";
import { Button } from "@/components/ui/button";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import type { OrdersCopy } from "./copy";

interface Line { skuNo: string; qty: string }

/**
 * 代客能选的履约方式：**到点自取那几种**（与后端 PROXY_FULFILLMENTS 同一份）。
 * 快递 / 自送 / 上门都要收货地址 —— 那是顾客的个人信息，客服也没法当面核对。
 */
const PROXY_FULFILLMENTS: FulfillmentType[] = ["STORE_PICKUP", "NEIGHBOR_PICKUP", "STORE_VERIFY"];

export function ProxyCreateDrawer({ c, open, limitText, onClose }: {
  c: OrdersCopy; open: boolean; limitText: string; onClose: () => void;
}) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const fulfillMap = useFulfillmentTypeMap();
  const [form, setForm] = useState({
    merchantNo: "", fulfillType: "STORE_PICKUP" as FulfillmentType,
    payMode: "OFFLINE" as "OFFLINE" | "ONLINE", reason: "",
  });
  const [lines, setLines] = useState<Line[]>([{ skuNo: "", qty: "1" }]);
  /** 顾客：按手机后四位在人档里找。**先有人，才有单** */
  const [phoneTail, setPhoneTail] = useState("");
  const [picked, setPicked] = useState<{ personNo: string; phoneTail: string | null } | null>(null);
  /**
   * 完整手机号：**没装过 App 的人**走这条 —— 后端按这个号建账号（走登录那条建户路），
   * 他日后用同一个号登录就能看到这张单。人档里找得到人时不用它。
   */
  const [fullPhone, setFullPhone] = useState("");
  /*
   * 幂等键跟着这份表单走，**提交成功后**才换一把（关掉抽屉不换）。
   * 连点两下 = 同一把钥匙 = 一单；顾客真要再来一单 = 新表单 = 新钥匙。
   */
  const [idemKey, setIdemKey] = useState(() => crypto.randomUUID());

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

  const merchants = useQuery({
    queryKey: ["merchants", "proxy"],
    enabled: open,
    // ★ 状态词是 ACTIVE 不是 APPROVED —— 后者是进件那条线的词（申请单审批通过），
    // 商家档案上从来没有过。写错的表现是**下拉框恒为空**：真后端返回 0 条，
    // 而页面看不出任何异常，客服只会以为「一个商家都没有」
    queryFn: () => api.listMerchants({ size: 100, status: "ACTIVE" }),
  });
  // 商品按所选商家过滤：跨商家下单在 mock 层就会被拒，选项里干脆不给
  const skus = useQuery({
    queryKey: ["skus", "proxy", form.merchantNo],
    queryFn: () => api.listSkus({ size: 100, merchantNo: form.merchantNo, status: "ON_SALE" }),
    enabled: !!form.merchantNo,
  });

  const reset = () => {
    setForm({ merchantNo: "", fulfillType: "STORE_PICKUP", payMode: "OFFLINE", reason: "" });
    setLines([{ skuNo: "", qty: "1" }]);
    setPhoneTail(""); setPicked(null); setFullPhone("");
    setIdemKey(crypto.randomUUID());
  };

  const create = useMutation({
    mutationFn: () =>
      api.createProxyOrder({
        userNo: customerUserNo || undefined,
        phone: customerUserNo ? undefined : fullPhone.trim(),
        merchantNo: form.merchantNo,
        fulfillType: form.fulfillType,
        payMode: form.payMode,
        reason: form.reason,
        idempotencyKey: idemKey,
        items: lines.filter((l) => l.skuNo).map((l) => ({ skuNo: l.skuNo, qty: Number(l.qty) })),
      }),
    onSuccess: (o) => {
      qc.invalidateQueries({ queryKey: ["orders"] });
      reset();
      onClose();
      notify.success(fill(c.toastProxyCreated, { no: o.orderNo }));
    },
  });

  const skuOf = (skuNo: string) => skus.data?.records.find((s) => s.skuNo === skuNo);
  const total = lines.reduce((s, l) => s + (skuOf(l.skuNo)?.prices.CN ?? 0) * (Number(l.qty) || 0), 0);

  return (
    <Drawer
      open={open}
      onOpenChange={(o) => !o && onClose()}
      title={c.proxyCreateTitle}
      width="w-[720px]"
      footer={
        <>
          <span className="me-auto self-center txt-body">{fill(c.proxyTotal, { amount: money(total) })}</span>
          <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
          <Button loading={create.isPending} disabled={!canSubmitCustomer} onClick={() => create.mutate()}>
            {c.btnProxyCreate}
          </Button>
        </>
      }
    >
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
            <Select id="px-merchant" className="w-full" value={form.merchantNo}
              onChange={(e) => { setForm((p) => ({ ...p, merchantNo: e.target.value })); setLines([{ skuNo: "", qty: "1" }]); }}>
              <option value="">{c.pickMerchant}</option>
              {merchants.data?.records.map((x) => <option key={x.merchantNo} value={x.merchantNo}>{x.name}</option>)}
            </Select>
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
              <Select className="flex-1" disabled={!form.merchantNo} value={l.skuNo}
                aria-label={c.fieldItems}
                onChange={(e) => setLines((p) => p.map((x, j) => (j === i ? { ...x, skuNo: e.target.value } : x)))}>
                <option value="">{form.merchantNo ? c.pickSku : c.pickMerchantFirst}</option>
                {skus.data?.records.map((s) => (
                  <option key={s.skuNo} value={s.skuNo}>
                    {s.title.zh} · {money(s.prices.CN ?? 0)} · {fill(c.stockLeft, { n: s.stock })}
                  </option>
                ))}
              </Select>
              <Input className="w-24" value={l.qty} aria-label={c.fieldQty}
                onChange={(e) => setLines((p) => p.map((x, j) => (j === i ? { ...x, qty: e.target.value } : x)))} />
              <Button size="sm" variant="ghost" disabled={lines.length === 1}
                onClick={() => setLines((p) => p.filter((_, j) => j !== i))}>
                {c.btnRemoveLine}
              </Button>
            </div>
          ))}
          <Button size="sm" variant="outline" disabled={!form.merchantNo}
            onClick={() => setLines((p) => [...p, { skuNo: "", qty: "1" }])}>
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
    </Drawer>
  );
}
