<script setup lang="ts">
import { bpToPercent } from "@ai-shop/core/money";
import { computed, ref } from "vue";
import { onShow } from "@dcloudio/uni-app";
import { api } from "@/api";
import { useCursorPager } from "@ai-shop/ui/pager";
import { pointsTypeStatusKey } from "@shared/utils/points-status";
import { datetime, isoDate } from "@shared/utils/format";
import type { BuyerPointsAccount } from "@/api/contract";

const accounts = ref<BuyerPointsAccount[]>([]);
const typeCode = ref("");
const entries = useCursorPager(async (cursor?: number) => {
  const page = await (cursor === undefined ? api.pointsEntries(typeCode.value) : api.pointsEntries(typeCode.value, cursor));
  return { records: page.rows, nextCursor: page.hasMore ? page.next : null };
}, { keep: (row, rows) => !rows.some((old) => old.entryNo === row.entryNo) });
const { rows: records, hasMore, loading, moreFailed, more } = entries;
/** 账户那一次取数：问过没有、失败没有 */
const asked = ref(false);
const accountsFailed = ref(false);
const loaded = computed(() => asked.value && (!typeCode.value || entries.loaded.value));
const failed = computed(() => accountsFailed.value || entries.failed.value);
let loadNo = 0;

const account = computed(() => accounts.value.find((a) => a.typeCode === typeCode.value));
const tabs = computed(() => accounts.value.map((a) => ({
  key: a.typeCode, label: a.name,
})));

async function selectType(next: string) {
  typeCode.value = next;
  await entries.reset();
}

async function load() {
  const token = ++loadNo;
  entries.clear();
  accounts.value = []; asked.value = false; accountsFailed.value = false;
  try {
    const result = await api.pointsAccounts();
    if (token !== loadNo) return;
    accounts.value = result;
    asked.value = true;
    const next = result.some(a => a.typeCode === typeCode.value) ? typeCode.value : result[0]?.typeCode;
    if (next) await selectType(next);
    else typeCode.value = "";
  } catch {
    if (token === loadNo) asked.value = accountsFailed.value = true;
  }
}

onShow(load);
function openOrder(no: string) {
  uni.navigateTo({url: `/pages/order/index?orderNo=${encodeURIComponent(no)}`});
}
</script>

<template>
  <sh-scaffold :title-key="'points.title'" :failed="failed" @retry="load">
    <sh-tabs v-if="tabs.length > 1" :items="tabs" :active="typeCode" @change="selectType"></sh-tabs>
    <view v-if="account" class="sh-card hero">
      <text class="txt-title">{{ account.name }}</text>
      <text class="txt-caption hero__label">{{ $t("points.balance") }}</text>
      <text class="txt-hero hero__v sh-num">{{ account.balance }}</text>
      <text class="txt-caption hero__scope">{{ $t("points.code") }}: {{ account.typeCode }}</text>
      <text class="txt-caption hero__scope">{{ $t("points.currency") }}: {{ account.currency }}</text>
      <text class="txt-caption hero__pending txt-primary sh-num">
        {{ $t("points.pendingCount", { n: account.pendingBalance }) }}
      </text>
      <text class="txt-caption hero__pending txt-primary sh-num">
        {{ $t("points.held", { n: account.heldBalance }) }}
      </text>
      <text v-if="account.frozen" class="txt-caption hero__pending txt-primary">{{ $t("points.frozen") }}</text>
      <text class="txt-caption hero__scope">{{ $t("points.typeStatus") }}: {{ $t(pointsTypeStatusKey(account.status, account.earningPaused)) }}</text>
    </view>

    <view v-if="account" class="sh-card block rules">
      <text class="txt-caption txt-bold rules__title">{{ $t("points.rules") }}</text>
      <text v-if="account.ratePoints && account.rateMinor" class="txt-caption rules__t">
        {{ $t("points.ruleRateRaw", { n: account.ratePoints, m: account.rateMinor, c: account.currency }) }}
      </text>
      <text class="txt-caption rules__t">{{ $t("points.ruleCap", { n: bpToPercent(account.deductRatioBp) }) }}</text>
      <text v-if="account.idleDays" class="txt-caption rules__t">
        {{ $t("points.idleRule", { n: account.idleDays }) }}
      </text>
      <text v-if="account.expireAt" class="txt-caption rules__t">
        {{ $t("points.expiresAt", { d: isoDate(account.expireAt) }) }}
      </text>
    </view>

    <view class="sh-card block">
      <text class="txt-title">{{ $t("points.records") }}</text>
      <view v-for="r in records" :key="r.entryNo" class="rec sh-row">
        <view class="sh-fill">
          <text class="txt-sub rec__title">{{ $t(`points.direction${r.direction || "OTHER"}`) }} · {{ $t(`points.bucket${r.bucket}`) }}</text>
          <view v-if="r.orderNo" class="txt-caption" @tap="openOrder(r.orderNo)">{{ $t("points.viewOrder") }}</view>
          <text v-if="r.businessRef" class="txt-caption rec__at">{{ r.businessRef }}</text>
          <text v-if="r.voucherDocumentNo || r.voucherNo" class="txt-caption rec__at">{{ r.voucherDocumentNo || r.voucherNo }}</text>
          <text class="txt-caption rec__at">{{ $t("points.posted") }}</text>
          <text class="txt-caption rec__at sh-num">{{ datetime(r.at) }}</text>
        </view>
        <view class="rec__right">
          <text class="txt-body rec__v sh-num" :class="r.points > 0 ? 'txt-primary' : 'is-danger'">
            {{ r.points > 0 ? "+" : "" }}{{ r.points }}
          </text>
          <text class="txt-caption rec__bal sh-num">{{ $t("points.after", { n: r.balanceAfter }) }}</text>
        </view>
      </view>
      <sh-empty bare v-if="!records.length" :pending="!loaded" :failed="failed"
        @retry="load" :text='$t("points.empty")'></sh-empty>
      <sh-more :has-more="hasMore" :loading="loading" :failed="moreFailed" @more="more"></sh-more>
    </view>
  </sh-scaffold>
</template>

<style scoped>
.hero { text-align: center; padding-top: 44rpx; padding-bottom: 36rpx; }
.hero__label, .hero__v, .hero__scope, .hero__pending { display: block; }
.hero__v, .hero__scope, .hero__pending { margin-top: 8rpx; }
.rules__title { display: block; margin-bottom: 16rpx; }
.rules__t { display: block; }
.rec { gap: 24rpx; margin-top: 28rpx; }
.rec__title { display: block; color: var(--sh-ink); }
.rec__at { display: block; margin-top: 4rpx; }
.rec__right { text-align: end; flex-shrink: 0; }
.rec__v, .rec__bal { display: block; }
.rec__bal { margin-top: 4rpx; }
</style>
