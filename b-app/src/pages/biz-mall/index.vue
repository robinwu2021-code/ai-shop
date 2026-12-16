<template>
  <sh-scaffold title-key="bizMall.store.title" :denied="!merchant.can('biz:store:admin')">
    <biz-store-tag readonly></biz-store-tag>
    <view class="sh-card">
      <view class="sh-row sh-row--between">
        <text class="txt-caption txt-quiet">{{ t("bizMall.store.hint") }}</text>
        <text class="sh-link" @tap="goOrders">{{ t("bizMall.orders.title") }}</text>
      </view>
    </view>

    <view v-if="currentPlan" class="sh-card">
      <text class="txt-caption txt-quiet">{{ t("bizMall.plans.current") }}</text>
      <text class="txt-strong">{{ currentPlan.displayName }}</text>
      <text v-if="currentPlan.planEndsAt" class="txt-sub">{{ t("bizMall.plans.until", { time: mallTime(currentPlan.planEndsAt) }) }}</text>
    </view>
    <sh-empty v-if="plansFailed" :failed="true" @retry="load"></sh-empty>
    <view v-for="plan in catalog?.plans" :key="plan.planVersionNo" class="sh-card">
      <text class="txt-strong">{{ plan.displayName }}</text>
      <text v-if="plan.summary" class="txt-sub">{{ plan.summary }}</text>
      <text v-if="plan.entitlementCodes.length" class="txt-caption">{{ plan.entitlementCodes.join(" · ") }}</text>
      <view v-for="option in plan.priceOptions" :key="option.skuVersionNo" class="sh-row sh-row--between">
        <text class="txt-caption">{{ option.title }} · {{ t("bizMall.checkout.days", { n: option.periodDays }) }} · {{ mallMoney({ currency: option.price.currency, minor: String(option.price.minor) }) }}</text>
        <text v-if="(option.purchaseAvailable ?? plan.purchaseAvailable) && planOffer(plan, option)?.available" class="sh-link plan-purchase" @tap="buyPlan(plan, option)">{{ t("bizMall.store.buy") }}</text>
        <text v-else class="txt-caption txt-quiet">{{ t("bizMall.err.CHECKOUT_UNAVAILABLE") }}</text>
      </view>
    </view>

    <sh-empty v-if="!items.length && !catalog?.plans.length" :pending="!loaded" :failed="failed" @retry="load"
      :text="String(t('bizMall.store.empty'))"></sh-empty>
    <text v-if="loaded && front && front.canProcure === false" class="sh-hint is-danger">{{ t("bizMall.store.cannotProcure") }}</text>

    <view v-for="i in regularItems" :key="i.versionNo" class="sh-card">
      <view class="sh-row sh-row--between">
        <text class="txt-strong">{{ i.name }}</text>
        <text class="txt-strong sh-num">{{ mallMoney(i.price) }}</text>
      </view>
      <text v-if="i.title && i.title !== i.name" class="txt-sub">{{ i.title }}</text>
      <text v-if="i.description" class="txt-caption txt-quiet">{{ i.description }}</text>
      <view class="sh-row sh-mt-xs chips">
        <text v-for="(k, n) in i.kinds" :key="n" class="sh-chip">{{ k }}</text>
      </view>
      <view v-if="i.available" class="sh-row sh-row--between sh-mt-md">
        <sh-stepper v-if="i.limit > 1" v-model="quantities[i.versionNo]" :min="1" :max="i.limit" />
        <text class="sh-link" @tap="buy(i)">{{ t("bizMall.store.buy") }}</text>
      </view>
      <text v-else-if="front?.canProcure" class="txt-caption txt-quiet">{{ t("bizMall.err.CHECKOUT_UNAVAILABLE") }}</text>
    </view>
  </sh-scaffold>
</template>

<script setup lang="ts">
// 平台商城（商家向平台采购）：列出本店经营类型能买的套餐、端包、硬件与组合套装。
// 按 SKU 公布的线下收款方式报价下单；能不能付款以报价结果为准 ——
// 银行转账和业务员收款共用订单与权益。
import { computed, ref } from "vue";

import { useI18n } from "vue-i18n";
import { api } from "@/api";
import { useMallOrderStore } from "@/shared/use-mall-order-store";
import { useMerchantStore } from "@/stores/merchant";
import { ROUTES } from "@/shared/nav";
import { mallCollectionMethods, mallMoney, mallTime } from "@/shared/mall";
import type { MallMoney, MallPlanCard, MallPlanCatalog, MallPlanOffer, MallPlanSource, MallStorefront } from "@/api/mall";

const { t } = useI18n();
const merchant = useMerchantStore();
const front = ref<MallStorefront | null>(null);
const catalog = ref<MallPlanCatalog | null>(null);
const currentPlan = ref<MallPlanSource | null>(null);
const plansFailed = ref(false);
let generation = 0;
const loaded = ref(false);
const failed = ref(false);
const quantities = ref<Record<string, number>>({});

interface Item {
  versionNo: string;
  skuNo?: string;
  planVersion?: string;
  name: string;
  title?: string;
  description?: string | null;
  price?: MallMoney;
  kinds: string[];
  limit: number;
  methods: string[];
  available: boolean;
}

const items = computed<Item[]>(() =>
  (front.value?.products ?? []).flatMap((p) =>
    (p.skus ?? [])
      .filter((s) => s.sku?.skuVersionNo)
      .map((s) => {
        const methods = mallCollectionMethods(s.offlineReadiness, front.value?.currency);
        return {
          versionNo: s.sku!.skuVersionNo!,
          skuNo: s.sku!.skuNo,
          planVersion: p.product?.kind === "PLAN" && s.sku!.components?.length === 1
            ? s.sku!.components[0]?.planVersionNo ?? undefined : undefined,
          name: p.product?.name ?? s.sku!.title ?? "",
          title: s.sku!.title,
          description: p.product?.description,
          price: s.sku!.price,
          limit: s.sku!.maxPerOrder ?? 1,
          methods,
          available: !!front.value?.canProcure && methods.length > 0,
          kinds: [...new Set((s.sku!.components ?? []).map((c) => String(t(`bizMall.kind.${c.kind}`))))],
        };
      }),
  ),
);

function planOffer(plan: MallPlanCard, option: MallPlanOffer) {
  return items.value.find(item => item.versionNo === option.skuVersionNo && item.skuNo === option.skuNo
    && item.planVersion === plan.planVersionNo && item.price?.currency === option.price.currency
    && String(item.price.minor) === String(option.price.minor) && front.value?.currency === option.price.currency);
}

function buyPlan(plan: MallPlanCard, option: MallPlanOffer) {
  const item = planOffer(plan, option);
  if ((option.purchaseAvailable ?? plan.purchaseAvailable) && item?.available) buy(item);
}

const regularItems = computed(() => {
  const planSkus = new Set(catalog.value?.plans.flatMap(plan => plan.priceOptions
    .map(option => planOffer(plan, option)?.versionNo)));
  return items.value.filter(item => !planSkus.has(item.versionNo));
});

async function load() {
  const request = ++generation;
  plansFailed.value = false;
  catalog.value = null;
  currentPlan.value = null;
  failed.value = false;
  const store = merchant.storeNo;
  front.value = null;
  loaded.value = false;
  try {
    const r = await api.mMallStorefront(store);
    if (request !== generation || store !== merchant.storeNo) return;
    if (r.store?.storeNo !== store) throw new Error("STORE_UNAVAILABLE");
    front.value = r;
    quantities.value = Object.fromEntries(items.value.map(i => [i.versionNo, 1]));
    if (!r.businessTypeCode) return;
    const [plans, subscription] = await Promise.allSettled([
      api.mMallPlans(store, r.businessTypeCode), api.mMallSubscriptionVersion(store),
    ]);
    if (request !== generation || store !== merchant.storeNo) return;
    if (plans.status === "fulfilled" && plans.value.businessTypeCode === r.businessTypeCode) catalog.value = plans.value;
    else plansFailed.value = true;
    if (subscription.status === "fulfilled" && subscription.value.storeNo === store) {
      currentPlan.value = subscription.value.currentPlan ?? subscription.value.free ?? null;
    } else plansFailed.value = true;
  } catch {
    if (request === generation && store === merchant.storeNo) failed.value = true;
  } finally {
    if (request === generation && store === merchant.storeNo) loaded.value = true;
  }
}

function buy(i: Item) {
  if (!i.available || front.value?.store?.storeNo !== merchant.storeNo) return;
  const q = `sku=${encodeURIComponent(i.versionNo)}&currency=${encodeURIComponent(front.value?.currency ?? "")}`
    + `&methods=${encodeURIComponent(i.methods.join(","))}&name=${encodeURIComponent(i.title || i.name)}&quantity=${quantities.value[i.versionNo] ?? 1}&store=${encodeURIComponent(merchant.storeNo)}`;
  uni.navigateTo({ url: `${ROUTES.bizMallCheckout}?${q}` });
}

function goOrders() {
  uni.navigateTo({ url: ROUTES.bizMallOrders });
}

useMallOrderStore(() => merchant.storeNo, load);
</script>

<style scoped>
.chips {
  gap: 8rpx;
  flex-wrap: wrap;
}
</style>
