<template>
  <sh-scaffold title-key="bizPay.flow.title" :denied="!merchant.can('mch:pay:statement')">
    <view class="sh-card">
      <view class="sh-row sh-row--between">
        <text class="sh-link" @tap="shift(-1)">{{ t("bizPay.flow.prevDay") }}</text>
        <text class="txt-strong sh-num">{{ day }}</text>
        <text class="sh-link" :class="{ 'is-disabled': isToday }" @tap="!isToday && shift(1)">{{ t("bizPay.flow.nextDay") }}</text>
      </view>
      <view class="sh-mt-md">
        <sh-kv between :label="String(t('bizPay.flow.paid'))">
          <text class="txt-sub sh-num">{{ data ? `${money(data.paidMinor, cur)} · ${t("bizPay.flow.count", { n: data.paidCount })}` : "—" }}</text>
        </sh-kv>
        <sh-kv between :label="String(t('bizPay.flow.refunded'))">
          <text class="txt-sub sh-num is-danger">{{ data ? `-${money(data.refundMinor, cur)} · ${t("bizPay.flow.count", { n: data.refundCount })}` : "—" }}</text>
        </sh-kv>
      </view>
    </view>

    <view v-if="canRefund && unsettled.length" class="sh-card">
      <text class="txt-strong">{{ t("bizPay.refund.pendingTitle") }}</text>
      <text class="sh-hint">{{ t("bizPay.refund.pendingHint") }}</text>
      <view v-for="p in unsettled" :key="p.key" class="sh-row--divided">
        <view class="sh-row sh-row--between">
          <text class="txt-caption sh-num">{{ p.storeOrderNo ?? p.payOrderNo }}</text>
          <text class="txt-strong sh-num is-danger">-{{ money(p.amountMinor, asCurrency(p.currency)) }}</text>
        </view>
        <view class="sh-row sh-row--between sh-mt-xs">
          <text class="txt-caption txt-quiet">{{ p.reason }}</text>
          <text class="sh-link" :class="{ 'is-disabled': busy }" @tap="once(() => resume(p))">{{ t("bizPay.refund.check") }}</text>
        </view>
      </view>
    </view>

    <view class="sh-card">
      <sh-empty v-if="!items.length" :pending="!loaded" :failed="failed" @retry="load" bare :text="String(t('bizPay.flow.empty'))"></sh-empty>
      <view v-for="i in items" :key="i.kind + i.no" class="sh-row--divided">
        <view class="sh-row sh-row--between">
          <text class="txt-caption sh-num">{{ i.no }}</text>
          <text class="txt-strong sh-num" :class="{ 'is-danger': i.kind === 'REFUND' }">
            {{ i.kind === "REFUND" ? "-" : "" }}{{ money(i.amountMinor, cur) }}
          </text>
        </view>
        <view class="sh-row sh-row--between sh-mt-xs">
          <text class="txt-caption txt-quiet">{{ i.kind === "REFUND" ? t("bizPay.flow.refundRow") : methodLabel(i.payMethod) }} · {{ timeOf(i.at) }}</text>
          <text v-if="i.kind === 'PAYMENT' && canRefund && book" class="sh-link" :class="{ 'is-disabled': busy }" @tap="once(() => refund(i))">{{ t(pendingOf(i) ? "bizPay.refund.check" : "bizPay.flow.refund") }}</text>
        </view>
      </view>
      <text v-if="truncated" class="txt-caption txt-quiet">{{ t("bizPay.flow.truncated", { n: items.length }) }}</text>
    </view>

    <view v-if="canRefund" class="sh-card">
      <text class="txt-strong">{{ t("bizPay.flow.refundsTitle") }}</text>
      <sh-empty v-if="!refunds.length" bare :text="String(t('bizPay.flow.noRefunds'))"></sh-empty>
      <view v-for="r in refunds" :key="r.payRefundNo" class="sh-row--divided">
        <view class="sh-row sh-row--between">
          <text class="txt-caption sh-num">{{ r.payRefundNo }}</text>
          <text class="txt-strong sh-num is-danger">-{{ money(r.amountMinor, asCurrency(r.currency)) }}</text>
        </view>
        <view class="sh-row sh-row--between sh-mt-xs">
          <text class="txt-caption txt-quiet">{{ r.reason || "" }}</text>
          <text class="txt-caption" :class="r.status === 'FAILED' || r.status === 'REJECTED' ? 'is-danger' : 'txt-quiet'">
            {{ t(`bizPay.refundStatus.${r.status}`) }}{{ r.pendingReason ? ` · ${t(`bizPay.refundPending.${r.pendingReason}`)}` : "" }}
          </text>
        </view>
      </view>
    </view>
  </sh-scaffold>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef } from "vue";
import { onShow } from "@dcloudio/uni-app";
import { useI18n } from "vue-i18n";
import { api } from "@/api";
import { useMerchantStore } from "@/stores/merchant";
import { money, toMajor, toMinor } from "@shared/utils/money";
import { idempotencyKey } from "@shared/net/http-client";
import { prompt, confirm } from "@ai-shop/ui/prompt";
import { serverAnswered } from "@ai-shop/core/pending-command";
import { pendingRefunds, type PendingRefund, type PendingRefunds } from "@/shared/pending-refund";
import type { CurrencyCode } from "@shared/types";
import type { OrderRefundLeg, OrderRefundPreview, OrderRefundResult, OrderRefundResultLeg, PayDailyStatement, PayRefundItem, PayStatementItem } from "@/api/pay";

const { t, te } = useI18n();
const merchant = useMerchantStore();
const canRefund = computed(() => merchant.can("mch:pay:refund"));

/** 业务日由后端按门店市场切；这里只负责在本地日历上前后翻 */
const todayStr = () => {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
};
const day = ref(todayStr());
const isToday = computed(() => day.value >= todayStr());
const data = ref<PayDailyStatement | null>(null);
const refunds = ref<PayRefundItem[]>([]);
const items = computed<PayStatementItem[]>(() => data.value?.items ?? []);
/** 合计按全天算、明细最多给 1000 条；笔数对不上就是没列全 */
const truncated = computed(() => !!data.value && data.value.paidCount + data.value.refundCount > items.value.length);
const cur = computed(() => asCurrency(data.value?.currency));
const loaded = ref(false);
const failed = ref(false);

function asCurrency(c: string | null | undefined): CurrencyCode {
  return (c || "CNY") as CurrencyCode;
}

function shift(n: number) {
  const d = new Date(day.value + "T00:00:00");
  d.setDate(d.getDate() + n);
  day.value = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
  data.value = null;
  loaded.value = false;
  load();
}

function timeOf(at: number | null) {
  if (!at) return "";
  const d = new Date(at);
  return `${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`;
}

function methodLabel(m: string | null) {
  const key = `bizPay.method.${m}`;
  return m && te(key) ? t(key) : t("bizPay.method.other");
}

/** 发出去还没弄清结果的退款；没读出来之前不给点退款，免得对同一笔又开一次 */
const pending = ref<PendingRefunds>({});
const book = shallowRef<ReturnType<typeof pendingRefunds> | null>(null);
const unsettled = computed(() => Object.values(pending.value));
const pendingOf = (i: PayStatementItem) => unsettled.value.find((p) => p.payOrderNo === i.payOrderNo);

async function loadPending() {
  await Promise.all([merchant.ensureProfile(), merchant.ensureStores()]);
  const merchantNo = merchant.profile?.merchantNo;
  book.value = merchantNo && merchant.storeNo ? pendingRefunds(pending, merchantNo, merchant.storeNo) : null;
}

/** 从点退款到有结果只走一遍，连点不会弹两次、发两次 */
const busy = ref(false);
async function once(act: () => Promise<void>) {
  if (busy.value) return;
  busy.value = true;
  try {
    await act();
  } finally {
    busy.value = false;
  }
}

/** 用原来的号、金额、原因再问一次 */
async function resume(p: PendingRefund) {
  const ok = await confirm({
    title: String(t("bizPay.refund.resumeTitle", { amount: money(p.amountMinor, asCurrency(p.currency)) })),
    hint: String(t("bizPay.refund.resumeHint")),
    danger: true,
  });
  if (ok) await send(p);
}

/** 先存好退款号再发，弄清结果才删；已有待确认的就发原来那一笔 */
async function send(draft: Omit<PendingRefund, "key">) {
  const command = book.value!(draft.storeOrderNo ?? draft.payOrderNo);
  try {
    const { payOrderNo, storeOrderNo, amountMinor, reason, key } = command.begin(() => ({ ...draft, key: idempotencyKey() }));
    if (storeOrderNo) {
      const said = orderResult(await api.mOrderRefund({ storeOrderNo, amountMinor, reason, requestKey: key }));
      command.clear();
      // 要退现金、要去刷卡机的得让店员看清楚再关，不用一闪而过的提示
      await confirm({ ...said, alert: true });
      await load();
    } else {
      const r = await api.mPayRefund({ payOrderNo, amountMinor, reason, outRefundNo: key });
      const title = String(t(`bizPay.refundStatus.${r.status}`));
      command.clear();
      uni.showToast({ title, icon: "none" });
      await loadRefunds();
    }
  } catch (e) {
    command.settle(e);
    const unknown = !!pending.value[draft.storeOrderNo ?? draft.payOrderNo] && !serverAnswered(e);
    uni.showToast({ title: String((unknown ? "" : (e as Error).message) || t(unknown ? "bizPay.refund.unknown" : "bizPay.common.failed")), icon: "none" });
  }
}

/**
 * 从收款那一行发起退款：金额默认填这笔的全额，原因必填 ——
 * 退款单上的原因是平台复核时唯一能看到的「为什么」。
 */
async function refund(i: PayStatementItem) {
  if (!i.payOrderNo) return;
  const waiting = pendingOf(i);
  if (waiting) return resume(waiting);
  // 收在门店订单上的要从订单退：一张订单可能收了好几笔，能退多少、从哪笔退由后端算
  let order: OrderRefundPreview;
  try {
    order = await api.mOrderRefundPreview({ payOrderNo: i.payOrderNo });
  } catch (e) {
    uni.showToast({ title: (e as Error).message || String(t("bizPay.common.failed")), icon: "none" });
    return;
  }
  const storeOrderNo = order.storeOrderNo;
  // 同一张订单的另一笔收款上可能有没弄清的退款
  const sameOrder = storeOrderNo && pending.value[storeOrderNo];
  if (sameOrder) return resume(sameOrder);
  const max = storeOrderNo ? order.refundableMinor : i.amountMinor;
  if (max <= 0) {
    uni.showToast({ title: String(t("bizPay.orderRefund.none")), icon: "none" });
    return;
  }
  const amount = await prompt({
    title: String(t("bizPay.refund.amount")),
    hint: String(t(storeOrderNo ? "bizPay.orderRefund.maxHint" : "bizPay.refund.maxHint", { amount: money(max, cur.value) })),
    value: toMajor(Math.min(i.amountMinor, max), cur.value),
    type: "digit",
  });
  if (amount == null) return;
  const minor = toMinor(amount, cur.value);
  if (!Number.isFinite(minor) || minor <= 0 || minor > max) {
    uni.showToast({ title: String(t("bizPay.refund.invalidAmount")), icon: "none" });
    return;
  }
  const reason = await prompt({ title: String(t("bizPay.refund.reason")), maxlength: 120 });
  if (reason == null || !reason.trim()) return;
  const draft = { payOrderNo: i.payOrderNo, storeOrderNo, amountMinor: minor, currency: cur.value, reason: reason.trim() };
  if (storeOrderNo) return refundOrder(storeOrderNo, draft);
  const ok = await confirm({
    title: String(t("bizPay.refund.confirmTitle", { amount: money(minor, cur.value) })),
    hint: String(t("bizPay.refund.confirmHint")),
    danger: true,
  });
  if (ok) await send(draft);
}

const legText = (l: OrderRefundLeg) => String(t(`bizPay.orderRefund.route.${l.route}`, { amount: money(l.amountMinor, cur.value) }));

async function refundOrder(storeOrderNo: string, draft: Omit<PendingRefund, "key">) {
  let plan: OrderRefundPreview;
  try {
    plan = await api.mOrderRefundPreview({ storeOrderNo, amountMinor: draft.amountMinor });
  } catch (e) {
    uni.showToast({ title: (e as Error).message || String(t("bizPay.common.failed")), icon: "none" });
    return;
  }
  const ok = await confirm({
    title: String(t("bizPay.refund.confirmTitle", { amount: money(draft.amountMinor, cur.value) })),
    hint: String(t("bizPay.orderRefund.legsHint", { legs: plan.legs.map(legText).join(" · ") })),
    danger: true,
  });
  if (ok) await send(draft);
}

/** 有几笔没退成也算有了结果：后端不会用原号重试失败的那几笔，要退得另开一次 */
function orderResult(r: OrderRefundResult) {
  const state = (l: OrderRefundResultLeg) =>
    l.failMessage || String(t(`bizPay.orderRefund.state.${l.nextStep === "NONE" ? l.outcome : l.nextStep}`));
  return {
    title: String(t(r.legs.some((l) => l.outcome === "FAILED") ? "bizPay.orderRefund.failedTitle" : "bizPay.orderRefund.resultTitle")),
    hint: r.legs.map((l) => `${legText(l)}：${state(l)}`).join("\n"),
  };
}

async function loadRefunds() {
  if (!canRefund.value) return;
  refunds.value = await api.mPayRefunds().catch(() => refunds.value);
}

async function load() {
  const asked = day.value;
  await loadPending().catch(() => { book.value = null; });
  try {
    const got = await api.mPayStatement(asked);
    if (asked !== day.value) return;
    data.value = got;
    failed.value = false;
  } catch {
    if (asked !== day.value) return;
    // 没取到就清掉，页面显示「—」：不留着旧数，也不显示成 0
    data.value = null;
    failed.value = true;
  }
  loaded.value = true;
  await loadRefunds();
}

onShow(load);
</script>
