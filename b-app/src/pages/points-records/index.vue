<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { onLoad, onShow } from "@dcloudio/uni-app";
import { api } from "@/api";
import { useCursorPager } from "@ai-shop/ui/pager";
import { useMerchantStore } from "@/stores/merchant";
import { datetime } from "@shared/utils/datetime";
import type { StorePointType } from "@shared/types";

const merchant = useMerchantStore();
const canView = computed(() => merchant.can("biz:finance"));
const typeCode = ref("");
const types = ref<StorePointType[]>([]);
const current = computed(() => types.value.find(type => type.typeCode === typeCode.value));

const NONE = { records: [], nextCursor: null };
const { rows, hasMore, loading, loaded, failed, moreFailed, load, reset, more } = useCursorPager(async (next?: number) => {
  if (next === undefined) {
    await Promise.all([merchant.ensureStores(), merchant.ensureScope()]);
    if (!canView.value || !merchant.storeNo) return NONE;
    const store = merchant.storeNo;
    const result = await api.mStorePointTypes();
    if (store !== merchant.storeNo) return NONE;
    types.value = result;
    if (!typeCode.value) typeCode.value = (result.find(x => x.status === "ACTIVE") ?? result[0])?.typeCode ?? "";
  }
  if (!typeCode.value) return NONE;
  if (!current.value) throw new Error("POINTS_TYPE_UNKNOWN");
  const page = await api.mStorePointEntries(typeCode.value, next ?? 0, 20);
  return { records: page.rows, nextCursor: page.hasMore ? page.next : null };
}, {
  scope: () => merchant.storeNo,
  keep: (row, listed) => !listed.some(old => old.entryNo === row.entryNo),
});
onLoad(params => { typeCode.value = String(params?.typeCode ?? ""); });
onShow(() => { void load(); });
watch(() => merchant.storeNo, () => {
  types.value = [];
  void reset();
});
function openOrder(no: string) {
  uni.navigateTo({url: `/pages/order/index?orderNo=${encodeURIComponent(no)}`});
}
</script>

<template>
  <sh-scaffold title-key="points.recordsTitle" :denied="!canView" :failed="failed" @retry="load()">
    <view class="sh-card"><view class="sh-card__head"><text class="txt-title">{{ current?.name }}</text></view>
      <text class="sh-muted"> · {{ merchant.currentStore?.name ?? merchant.storeNo }}</text></view>
    <sh-empty v-if="!rows.length" :pending="!loaded" :failed="failed" @retry="load()"
      :text="$t('points.recordsEmpty')" />
    <view v-for="entry in rows" :key="entry.id" class="sh-card sh-mt-xs">
      <view class="sh-row sh-row--between"><text>{{ $t(`points.direction${entry.direction || "OTHER"}`) }} · {{ $t(`points.bucket${entry.bucket}`) }}</text>
        <text class="sh-num">{{ entry.deltaPoints > 0 ? '+' : '' }}{{ entry.deltaPoints }}</text></view>
      <view class="sh-row sh-row--between"><text v-if="entry.voucherDocumentNo || entry.voucherNo" class="txt-caption sh-muted">{{ entry.voucherDocumentNo || entry.voucherNo }}</text>
        <text class="txt-caption sh-muted">{{ datetime(entry.at) }}</text></view>
      <view v-if="entry.orderNo && merchant.can('biz:order:view')" class="txt-caption" @tap="openOrder(entry.orderNo)">{{ $t("points.viewOrder") }}</view>
      <text v-if="entry.businessRef" class="txt-caption sh-muted">{{ entry.businessRef }}</text>
      <text class="txt-caption sh-muted">{{ $t("points.posted") }}</text>
      <text class="txt-caption sh-muted">{{ $t("points.balanceAfter") }}: {{ entry.afterPoints }}</text>
    </view>
    <sh-more :has-more="hasMore" :loading="loading" :failed="moreFailed" @more="more"></sh-more>
  </sh-scaffold>
</template>
