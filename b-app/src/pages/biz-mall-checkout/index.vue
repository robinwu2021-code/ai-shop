<template>
  <sh-scaffold title-key="bizMall.checkout.title" :denied="!merchant.can('biz:store:admin')">
    <biz-store-tag readonly></biz-store-tag>
    <view v-if="methods.length > 1 && store === merchant.storeNo" class="sh-card">
      <text class="txt-strong">{{ t("bizMall.collection.choose") }}</text>
      <view v-for="method in methods" :key="method" class="sh-row sh-row--between sh-mt-sm" :data-method="method" @tap="chooseMethod(method)">
        <text>{{ t(`bizMall.collection.${method}`) }}</text><sh-check :model-value="collectionMethod === method"></sh-check>
      </view>
    </view>
    <sh-empty v-if="store && merchant.storeNo && store !== merchant.storeNo"
      :text="String(t('bizMall.err.STORE_UNAVAILABLE'))"></sh-empty>
    <sh-empty v-else-if="!quote" :pending="quoting" :failed="!!quoteError" @retry="requote"
      :text="quoteError || String(t('bizMall.checkout.quoting'))"></sh-empty>

    <template v-else>
      <view class="sh-card">
        <text class="txt-strong">{{ name }} × {{ quantity }}</text>
        <view v-for="(c, i) in quote.components ?? []" :key="c.componentNo ?? i" class="sh-row sh-row--between sh-mt-xs">
          <text class="txt-sub">
            {{ t(`bizMall.kind.${c.kind}`) }}<text v-if="c.cycleDays"> · {{ t("bizMall.checkout.days", { n: c.cycleDays }) }}</text>
            <text v-if="c.quantity && c.quantity > 1"> × {{ c.quantity }}</text>
          </text>
        </view>
        <view class="sh-mt-md">
          <sh-kv between :label="String(t('bizMall.checkout.total'))"><text class="sh-num">{{ mallMoney(quote.total) }}</text></sh-kv>
          <text v-if="upgrade" class="sh-hint txt-quiet">{{ t("bizMall.checkout.upgradeHint") }}</text>
          <sh-kv v-if="upgrade" between :label="String(t('bizMall.checkout.upgradeCredit'))"><text>{{ mallMoney(quote.credit) }}</text></sh-kv>
          <sh-kv between :label="String(t('bizMall.checkout.payable'))"><text class="txt-strong sh-num">{{ mallMoney(quote.payable) }}</text></sh-kv>
        </view>
        <text class="sh-hint txt-quiet">{{ t("bizMall.checkout.expiresAt", { time: mallTime(quote.expiresAt) }) }}</text>
      </view>

      <view v-if="needsAddress" class="sh-card">
        <text class="txt-strong">{{ t("bizMall.address.title") }}</text>
        <sh-section :title="String(t('bizMall.address.recipient'))">
          <sh-go :text="address.recipient || String(t('bizMall.address.required'))" @tap="ask('recipient', 64)"></sh-go>
        </sh-section>
        <sh-section :title="String(t('bizMall.address.phone'))">
          <sh-go :text="address.phone || String(t('bizMall.address.required'))" @tap="ask('phone', 32, 'number')"></sh-go>
        </sh-section>
        <sh-section :title="String(t('bizMall.address.city'))">
          <sh-go :text="address.city || String(t('bizMall.address.optional'))" @tap="ask('city', 64)"></sh-go>
        </sh-section>
        <sh-section :title="String(t('bizMall.address.line'))">
          <sh-go :text="address.addressLine || String(t('bizMall.address.required'))" @tap="ask('addressLine', 200)"></sh-go>
        </sh-section>
        <sh-section :title="String(t('bizMall.address.postal'))">
          <sh-go :text="address.postalCode || String(t('bizMall.address.optional'))" @tap="ask('postalCode', 16)"></sh-go>
        </sh-section>
      </view>

      <view class="sh-card">
        <text class="txt-strong">{{ t(`bizMall.collection.${collectionMethod}`) }}</text>
        <text class="sh-hint txt-quiet">{{ t(collectionMethod === "SALES_COLLECTION" ? "bizMall.collection.salesHint" : "bizMall.checkout.offlineHint") }}</text>
        <view class="sh-btn sh-mt-md" :class="{ 'is-disabled': !ready || placing }" @tap="place">
          {{ t("bizMall.checkout.submit") }}
        </view>
        <text v-if="placeError" class="sh-hint is-danger">{{ placeError }}</text>
        <text v-else-if="pending && !placing" class="sh-hint">{{ t("bizMall.checkout.pendingHint") }}</text>
      </view>
    </template>
  </sh-scaffold>
</template>

<script setup lang="ts">
// 确认商城订单：服务端报价（线下转账口径）→ 有硬件时填收货地址 → 下单 → 发出付款指引 → 去订单详情付款。
//
// 下单与发指引是两步：下单成功、发指引失败时订单已经在了，**不能让商家再下一单**，
// 直接带去订单详情，那里会重试发指引。
//
// 下单号跟着报价走，提交时生成并先存到设备上：结果没弄清之前（离开页面也算）只用原报价、原下单号，
// 不重新报价；确定上次没下成才换新的。
import { computed, reactive, ref, shallowRef, watch, type Ref } from "vue";
import { onLoad } from "@dcloudio/uni-app";
import { useI18n } from "vue-i18n";
import { api } from "@/api";
import { useMerchantStore } from "@/stores/merchant";
import { ROUTES } from "@/shared/nav";
import { countryOf, hasHardware, isMallCollectionMethod, mallErrorText, mallMoney, mallTime } from "@/shared/mall";
import { findPlacedOrder, type PendingPlacement } from "@/shared/mall-pending";
import { prompt } from "@ai-shop/ui/prompt";
import { REJECTED_OR_BLOCKED_CODES, rejectedWith } from "@ai-shop/core/pending-command";
import { uniPendingCommand } from "@shared/ports/pending-command";
import { idempotencyKey } from "@shared/net/http-client";
import type { MallCollectionMethod, MallQuote, MallShippingAddress } from "@/api/mall";

const { t, te } = useI18n();
const merchant = useMerchantStore();
const err = (e: unknown) => mallErrorText(e, (k, v) => String(v ? t(k, v) : t(k)), te);

const methods = ref<MallCollectionMethod[]>(["BANK_TRANSFER"]);
const collectionMethod = ref<MallCollectionMethod>("BANK_TRANSFER");
function chooseMethod(method: MallCollectionMethod) {
  if (placing.value || pending.value || !methods.value.includes(method) || method === collectionMethod.value) return;
  collectionMethod.value = method;
  void requote();
}
const sku = ref("");
const quantity = ref(1);
const store = ref("");
const currency = ref("");
const name = ref("");
const quote = ref<MallQuote | null>(null);
const quoting = ref(true);
const upgrade = ref(false);
const routeLoaded = ref(false);
let quoteRequest = 0;
const quoteError = ref("");
const placing = ref(false);
const placeError = ref("");
/** 这位操作员在这家店买这件商品、还没弄清结果的那一次。换店就换一份，先发出去的只动自己那份 */
const box = shallowRef<ReturnType<typeof openBox> | null>(null);
const pending = computed(() => box.value?.cell.value ?? null);
function openBox(storeNo: string, actor: string) {
  const cell: Ref<PendingPlacement | null> = ref(null);
  const key = ["mall-checkout", merchant.profile?.merchantNo ?? "", storeNo, actor, sku.value, quantity.value, currency.value]
    .map(encodeURIComponent).join(":");
  return { cell, command: uniPendingCommand(cell, () => key) };
}
const address = reactive<MallShippingAddress>({ recipient: "", phone: "", city: "", addressLine: "", postalCode: "" });

const needsAddress = computed(() => hasHardware(quote.value?.components));
const ready = computed(() =>
  !!store.value && store.value === merchant.storeNo && !!quote.value?.quoteNo && (!needsAddress.value || !!(address.recipient && address.phone && address.addressLine)));

async function requote() {
  const request = ++quoteRequest;
  quote.value = null;
  box.value = null;
  upgrade.value = false;
  quoteError.value = "";
  quoting.value = true;
  if (!routeLoaded.value || !merchant.storeNo) return;
  // A link without a store is bound once, when the merchant session is restored.
  if (!store.value) store.value = merchant.storeNo;
  if (store.value !== merchant.storeNo) { quoting.value = false; return; }
  if (!methods.value.length || !Number.isSafeInteger(quantity.value) || quantity.value < 1) {
    quoting.value = false;
    quoteError.value = err(new Error("INVALID_REQUEST"));
    return;
  }
  try {
    const targetStore = store.value;
    const [{ actorKey }] = await Promise.all([api.mManagementContext(), merchant.ensureProfile()]);
    if (request !== quoteRequest) return;
    box.value = openBox(targetStore, actorKey);
    const saved = box.value.command.restore();
    if (saved) {
      const orderNo = await findPlacedOrder(targetStore, saved.quote);
      if (request !== quoteRequest) return;
      if (orderNo) return await openPlaced(orderNo);
      collectionMethod.value = saved.collectionMethod;
      upgrade.value = saved.upgrade;
      quote.value = saved.quote;
      return;
    }
    const result = await api.mMallOfflineQuote(targetStore, {
      lines: [{ skuVersionNo: sku.value, quantity: quantity.value }],
      currency: currency.value, collectionMethod: collectionMethod.value,
    }).catch(async (error: unknown) => {
      if (!(error instanceof Error) || error.message !== "UPGRADE_REQUIRED" || quantity.value !== 1) throw error;
      const [catalog, subscription] = await Promise.all([
        api.mMallStorefront(targetStore), api.mMallSubscriptionVersion(targetStore),
      ]);
      if (request !== quoteRequest || merchant.storeNo !== targetStore) throw error;
      const selected = catalog.products?.flatMap(product => product.skus ?? [])
        .find(item => item.sku?.skuVersionNo === sku.value)?.sku;
      const plans = selected?.components?.filter(component => component.kind === "PLAN") ?? [];
      if (catalog.store?.storeNo !== targetStore || subscription.storeNo !== targetStore ||
          subscription.entitlementVersion == null || plans.length !== 1 || !plans[0]?.planVersionNo) throw error;
      upgrade.value = true;
      return api.mMallOfflineUpgradeQuote(targetStore, {
        targetSkuVersionNo: sku.value, targetPlanVersionNo: plans[0].planVersionNo,
        expectedEntitlementVersion: subscription.entitlementVersion, operationNo: idempotencyKey(), currency: currency.value, collectionMethod: collectionMethod.value,
      });
    });
    if (request === quoteRequest && store.value === merchant.storeNo) quote.value = result;
  } catch (e) {
    if (request === quoteRequest) quoteError.value = err(e);
  } finally {
    if (request === quoteRequest) quoting.value = false;
  }
}

async function ask(field: "recipient" | "phone" | "city" | "addressLine" | "postalCode", maxlength: number, type?: "number") {
  const v = await prompt({ title: String(t(`bizMall.address.${field === "addressLine" ? "line" : field === "postalCode" ? "postal" : field}`)),
    value: address[field] ?? "", maxlength, ...(type ? { type } : {}) });
  if (v != null) address[field] = v.trim();
}

/** 上次那一单其实下成了：带去看那一单，不再报价 */
async function openPlaced(orderNo: string) {
  uni.showToast({ title: String(t("bizMall.checkout.recovered")), icon: "none" });
  await openOrder(orderNo);
}

async function openOrder(orderNo: string) {
  const targetStore = store.value;
  box.value?.command.clear();
  // 指引发不出去不挡路：订单已建，详情页会再发
  await api.mMallIssueInstructions(targetStore, orderNo).catch(() => undefined);
  if (targetStore !== merchant.storeNo) return;
  uni.redirectTo({ url: `${ROUTES.bizMallOrder}?orderNo=${encodeURIComponent(orderNo)}` });
}

/** 后端说得出原因的拒绝：整笔回滚，这一次没有下成。断网、超时、5xx 都不算 */
function refused(e: unknown): boolean {
  const reason = e instanceof Error ? e.message : "";
  return rejectedWith(REJECTED_OR_BLOCKED_CODES)(e) || (/^[A-Z][A-Z0-9_]+$/.test(reason) && te(`bizMall.err.${reason}`));
}

async function place() {
  const mine = box.value;
  if (!ready.value || placing.value || !mine) return;
  placeError.value = "";
  if (store.value !== merchant.storeNo) { placeError.value = err(new Error("STORE_UNAVAILABLE")); return; }
  const targetStore = store.value;
  const shown = quote.value!;
  let resent: boolean, sent: PendingPlacement;
  try {
    resent = !!mine.command.restore();
    sent = mine.command.begin(() => ({
      key: idempotencyKey(), quote: shown, collectionMethod: collectionMethod.value, upgrade: upgrade.value,
    }));
  } catch {
    placeError.value = String(t("bizMall.checkout.notSaved"));
    return;
  }
  // 另一个页面已经发过一次：先弄清那一次，不拿眼前这份报价去下单
  if (sent.quote.quoteNo !== shown.quoteNo) { await requote(); return; }
  placing.value = true;
  try {
    const order = await api.mMallPlaceOrder(targetStore, {
      quoteNo: sent.quote.quoteNo!,
      idempotencyKey: sent.key,
      shippingAddress: needsAddress.value
        ? { ...address, countryCode: countryOf(currency.value), city: address.city || null, postalCode: address.postalCode || null, region: null }
        : null,
    });
    if (!order?.orderNo) throw new Error("");
    if (box.value === mine) await openOrder(order.orderNo);
    else mine.command.clear();
  } catch (e) {
    const moved = () => box.value !== mine;
    if (!refused(e)) {
      if (!moved()) placeError.value = String(t("bizMall.checkout.unknown"));
      return;
    }
    const reason = e instanceof Error ? e.message : "";
    // 重发被拒说明不了上一次；报价已用、同号内容不同（重填的地址不一样）更可能是已经下成。过期例外：成了就不会答过期
    if ((resent && reason !== "QUOTE_EXPIRED") || /QUOTE_USED|IDEMPOTENCY_CONFLICT/.test(reason)) {
      const found = await findPlacedOrder(targetStore, sent.quote).catch(() => undefined);
      if (moved()) return;
      if (found === undefined) { placeError.value = String(t("bizMall.checkout.unknown")); return; }
      if (found) { await openPlaced(found); return; }
    }
    mine.command.clear();
    if (moved()) return;
    placeError.value = err(e);
    // 报价过期 / 已用：重新报价，金额以新报价为准
    if (resent || /QUOTE_(EXPIRED|USED)|VERSION_CONFLICT/.test(reason)) await requote();
  } finally {
    placing.value = false;
  }
}

onLoad((q) => {
  const supplied = decodeURIComponent(String(q?.methods ?? "BANK_TRANSFER")).split(",");
  methods.value = [...new Set(supplied.filter(isMallCollectionMethod))];
  collectionMethod.value = methods.value[0] ?? "BANK_TRANSFER";
  store.value = String(q?.store ?? "");
  quantity.value = Number(q?.quantity ?? 1);
  sku.value = decodeURIComponent(String(q?.sku ?? ""));
  currency.value = decodeURIComponent(String(q?.currency ?? ""));
  const rawName = String(q?.name ?? "");
  try { name.value = decodeURIComponent(rawName); } catch { name.value = rawName; }
  routeLoaded.value = true;
});
watch([routeLoaded, () => merchant.storeNo], requote);
</script>
