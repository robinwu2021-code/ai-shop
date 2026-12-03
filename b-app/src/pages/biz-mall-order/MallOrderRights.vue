<template>
  <view class="sh-card">
    <text class="txt-strong">{{ t("bizMall.plans.delivery") }}</text>
    <sh-empty v-if="failed" :failed="true" @retry="load"></sh-empty>
    <text v-if="plan" class="txt-sub">{{ t("bizMall.plans.current") }} · {{ plan }}</text>
    <view v-for="source in sources" :key="source.periodNo" class="sh-row--divided">
      <text class="txt-caption">{{ source.periodNo }} · {{ source.lifecycle }}</text>
      <view v-for="code in source.entitlementCodes" :key="code" class="sh-mt-xs">
        <text class="txt-sub">{{ code }}</text>
        <text v-for="slice in intervals(source.periodNo, code)" :key="slice.startsAt" class="txt-caption">
          {{ mallTime(slice.startsAt) }} – {{ slice.endsAt == null ? t("bizMall.plans.permanent") : mallTime(slice.endsAt) }}
        </text>
        <text v-if="rights && intervals(source.periodNo, code).length === 0" class="txt-caption">{{ t("bizMall.plans.noInterval") }}</text>
        <text v-for="feature in usable(code)" :key="feature.featureCode" class="sh-chip">{{ feature.featureCode }}</text>
      </view>
    </view>
    <text v-if="!sources.length" class="txt-sub">{{ t("bizMall.plans.pending") }}</text>
  </view>
</template>

<script setup lang="ts">
import { ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { api } from "@/api";
import type { MallOrderDetail, MallStoreFeatures, MallStoreRights } from "@/api/mall";
import { mallTime } from "@/shared/mall";

const props = defineProps<{ storeNo: string; sources: NonNullable<MallOrderDetail["deliveredSources"]> }>();
const { t } = useI18n();
const rights = ref<MallStoreRights | null>(null);
const features = ref<MallStoreFeatures | null>(null);
const plan = ref("");
const failed = ref(false);
let generation = 0;

async function load() {
  const request = ++generation;
  const store = props.storeNo;
  plan.value = "";
  features.value = null;
  rights.value = null;
  failed.value = false;
  const [rightsResult, featuresResult, subscription] = await Promise.allSettled([
    api.mMallRights(store), api.mMallFeatures(store), api.mMallSubscriptionVersion(store),
  ]);
  if (request !== generation || store !== props.storeNo) return;
  if (rightsResult.status === "fulfilled" && rightsResult.value.storeNo === store) rights.value = rightsResult.value;
  else failed.value = true;
  if (featuresResult.status === "fulfilled" && featuresResult.value.storeNo === store) features.value = featuresResult.value;
  else failed.value = true;
  if (subscription.status === "fulfilled" && subscription.value.storeNo === store) {
    plan.value = (subscription.value.currentPlan ?? subscription.value.free)?.displayName ?? "";
  } else failed.value = true;
}

function intervals(period: string, code: string) {
  return rights.value?.items.find(item => item.entitlementCode === code)?.slices.filter(slice => slice.sourceNo === period) ?? [];
}
function usable(code: string) {
  return features.value?.features.filter(feature => feature.entitlementCode === code && feature.canUse) ?? [];
}

watch(() => [props.storeNo, props.sources], load, { immediate: true });
</script>
