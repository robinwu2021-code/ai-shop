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
      </view>
    </template>
  </sh-scaffold>
</template>

<script setup lang="ts">
// 确认商城订单：服务端报价（线下转账口径）→ 有硬件时填收货地址 → 下单 → 发出付款指引 → 去订单详情付款。
//
// 下单与发指引是两步：下单成功、发指引失败时订单已经在了，**不能让商家再下一单**，
// 直接带去订单详情，那里会重试发指引。幂等键在进页时生成一次，重复点不会下两单。
import { computed, reactive, ref, watch } from "vue";
import { onLoad } from "@dcloudio/uni-app";
import { useI18n } from "vue-i18n";
import { api } from "@/api";
import { useMerchantStore } from "@/stores/merchant";
import { ROUTES } from "@/shared/nav";
import { countryOf, hasHardware, isMallCollectionMethod, mallErrorText, mallMoney, mallTime } from "@/shared/mall";
import { prompt } from "@ai-shop/ui/prompt";
import { idempotencyKey } from "@shared/net/http-client";
import type { MallCollectionMethod, MallQuote, MallShippingAddress } from "@/api/mall";

const { t, te } = useI18n();
const merchant = useMerchantStore();
const err = (e: unknown) => mallErrorText(e, (k, v) => String(v ? t(k, v) : t(k)), te);

const methods = ref<MallCollectionMethod[]>(["BANK_TRANSFER"]);
const collectionMethod = ref<MallCollectionMethod>("BANK_TRANSFER");
function chooseMethod(method: MallCollectionMethod) {
  if (placing.value || !methods.value.includes(method) || method === collectionMethod.value) return;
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
const key = idempotencyKey();
const address = reactive<MallShippingAddress>({ recipient: "", phone: "", city: "", addressLine: "", postalCode: "" });

const needsAddress = computed(() => hasHardware(quote.value?.components));
const ready = computed(() =>
  !!store.value && store.value === merchant.storeNo && !!quote.value?.quoteNo && (!needsAddress.value || !!(address.recipient && address.phone && address.addressLine)));

async function requote() {
  const request = ++quoteRequest;
  quote.value = null;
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

async function place() {
  if (!ready.value || placing.value) return;
  placing.value = true;
  placeError.value = "";
  if (store.value !== merchant.storeNo) { placing.value = false; placeError.value = err(new Error("STORE_UNAVAILABLE")); return; }
  try {
    const order = await api.mMallPlaceOrder(store.value, {
      quoteNo: quote.value!.quoteNo!,
      idempotencyKey: key,
      shippingAddress: needsAddress.value
        ? { ...address, countryCode: countryOf(currency.value), city: address.city || null, postalCode: address.postalCode || null, region: null }
        : null,
    });
    // 指引发不出去不挡路：订单已建，详情页会再发
    await api.mMallIssueInstructions(store.value, order.orderNo!).catch(() => undefined);
    if (store.value !== merchant.storeNo) return;
    uni.redirectTo({ url: `${ROUTES.bizMallOrder}?orderNo=${encodeURIComponent(order.orderNo!)}` });
  } catch (e) {
    placeError.value = err(e);
    // 报价过期 / 已用：重新报价，金额以新报价为准
    if (/QUOTE_(EXPIRED|USED)|VERSION_CONFLICT/.test(e instanceof Error ? e.message : "")) await requote();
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
