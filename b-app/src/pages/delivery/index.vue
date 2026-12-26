<script setup lang="ts">
import { useMerchantStore } from "@/stores/merchant";

const merchant = useMerchantStore();
// 商家自送（B-11.4.6 / 4.7）。
//
// ⚠️ **不做骑手系统**（ADR-005 §5）：小店老板骑电动车送两条街，他要的是「点一下已送达」，
// 不是位置回传和轨迹回放。这一条做重了店主不会用，送货上门这条线就是废的。
import { computed, ref } from "vue";
import { onReachBottom, onShow } from "@dcloudio/uni-app";
import { useI18n } from "vue-i18n";
import { api } from "@/api";
import { money, toMajor, toMinor } from "@shared/utils/money";
import { FULFILLMENT } from "@shared/utils/constants";
import type { DeliveryRule, Order } from "@shared/types";

const { t } = useI18n();

/**
 * 配送规则。**只有能改门店经营面的人才拿得到**（`/biz/delivery/rule` 要 `biz:store`）。
 *
 * 拿不到时是 `null` 而不是那份默认值 —— 默认值会让店员看到一张
 * 「半径 3000 米、起送 0 元」的规则卡，那是**编出来的**：他没权限读，
 * 屏幕上却显示了一个具体数字，而店里真实的规则可能完全不同。
 */
const rule = ref<DeliveryRule | null>(null);
/** 我能不能改配送规则 —— 决定规则卡片画不画 */
const canRule = computed(() => merchant.can("biz:store"));
/** 表单用主单位（元），保存时换回最小单位 —— 店主输 20，存 2000 */
const form = ref({ radius: "3000", minOrder: "0", fee: "0", freeThreshold: "0" });
const orders = ref<Order[]>([]);
const busy = ref("");

/** 待送的总单数（后端数的），不是已加载的条数 */
const total = ref(0);
const page = ref(1);
const loading = ref(false);
let requestSerial = 0;

/*
 * 两件事各自取，**不用裸 Promise.all**。
 *
 * 这一页的门禁是 `biz:ship`，而规则接口要的是 `biz:store` —— 店员与配送员
 * 有前者没有后者。原先一个 Promise.all 把两件事绑在一起，规则被 70006 拒
 * 就整体 reject，**待送列表也一起没了**：配送员打开为他而设的页面，看到的是一片空白。
 *
 * 而工作台「待配送」格子的权限正是 `biz:ship`，它每天都在把配送员往这儿送。
 */
/** 首屏到过没有。**不是 `loading`** —— 那个含下拉刷新，刷新时把列表换成空态是另一个 bug */
const loaded = ref(false);
/** 这次没取到。**与「确定为空」是两件事** —— 网络不通时不该显示「还没有…」 */
const failed = ref(false);

/**
 * 待送的单。**状态与履约方式交给后端筛**，触底接着翻：
 * 端上筛的话，最近 50 单里没有自送单时这一页是空的，而更早的单还等着送。
 */
async function loadOrders(next = false) {
  if (next && (loading.value || orders.value.length >= total.value)) return;
  const serial = ++requestSerial;
  loading.value = true;
  try {
    const requestedPage = next ? page.value + 1 : 1;
    const res = await api.mOrderList({
      status: "PAID", fulfillments: [FULFILLMENT.DELIVERY], page: requestedPage, size: 50,
    });
    if (serial !== requestSerial) return;
    orders.value = next ? [...orders.value, ...res.records] : res.records;
    total.value = res.total;
    page.value = requestedPage;
    failed.value = false;
  } catch {
    if (serial === requestSerial) failed.value = true;
  } finally {
    if (serial === requestSerial) loading.value = false;
  }
}

async function load() {
  try {
    /*
     * **先等权限到位**。`can()` 在 perms 没加载时一律 false（fail-closed），
     * 而深链进来时 `onShow` 会早于外壳的 `ensureScope` 跑完 ——
     * 不等的话老板刷新这一页也看不到规则卡，且**不会重试**：
     * 那正是「判权状态没加载 = 界面被自己锁死」这个老问题的新形态。
     */
    await merchant.ensureScope();
    const [r] = await Promise.all([
      canRule.value ? api.mDeliveryRule() : Promise.resolve(null),
      loadOrders(),
    ]);
    rule.value = r;
    if (r) {
      form.value = {
        radius: String(r.radius),
        minOrder: toMajor(r.minOrderMinor),
        fee: toMajor(r.feeMinor),
        freeThreshold: toMajor(r.freeThresholdMinor),
      };
    }
  } catch {
    failed.value = true;
  }
  loaded.value = true;
}

async function saveRule() {
  rule.value = await api.mSaveDeliveryRule({
    radius: Number(form.value.radius) || 0,
    minOrderMinor: toMinor(form.value.minOrder),
    feeMinor: toMinor(form.value.fee),
    freeThresholdMinor: toMinor(form.value.freeThreshold),
  });
  uni.showToast({ title: t("common.saved"), icon: "none" });
}

/**
 * 拨号。**脱敏号拨不通，所以只在拿到完整号时才让点** ——
 * 一个点了没反应的电话号码比不显示更糟。
 */
function call(o: Order) {
  const phone = o.receiver?.phone;
  if (!phone || phone.includes("*")) return;
  uni.makePhoneCall({ phoneNumber: phone });
}

async function delivered(o: Order) {
  if (busy.value) return;
  busy.value = o.orderNo;
  try {
    await api.mDelivered(o.orderNo);
    uni.showToast({ title: t("order.deliveredDone"), icon: "none" });
    await load();
  } catch (e) {
    uni.showToast({ title: (e as Error).message, icon: "none" });
  } finally {
    busy.value = "";
  }
}

onShow(load);
onReachBottom(() => { void loadOrders(true); });
</script>

<template>
  <sh-scaffold title-key="delivery.title" :denied="!merchant.can('biz:ship')">
    <!-- 当前门店只读标记：配送规则是**这家店**的（/biz/delivery/rule 全程按当前门店）——
         界面上不说清是哪家店，多店店主会在另一家店上动手，而且没有任何症状。
         只在多店时渲染（单店没有歧义可消）；切店入口在工作台，这里不带动作。 -->
    <biz-store-tag readonly></biz-store-tag>

    <text class="txt-display">{{ $t("delivery.title") }}</text>

    <!--
      规则卡片只给能改门店经营面的人（`biz:store`）。店员与配送员进得来这一页
      （他们有 `biz:ship`），但读不到规则 —— 画一张空表格让他填、点保存报 70006，
      比不画它更糟。
    -->
    <view v-if="canRule && rule" class="sh-card sh-mt-sm">
      <text class="txt-title">{{ $t("delivery.rule") }}</text>

      <view class="field">
        <text class="field__label">{{ $t("delivery.radius") }}</text>
        <input maxlength="3" v-model="form.radius" class="field__input sh-num" type="number" />
      </view>
      <view class="field">
        <text class="field__label">{{ $t("delivery.minOrder") }}</text>
        <input maxlength="10" v-model="form.minOrder" class="field__input sh-num" type="digit" />
      </view>
      <view class="field">
        <text class="field__label">{{ $t("delivery.fee") }}</text>
        <input maxlength="10" v-model="form.fee" class="field__input sh-num" type="digit" />
      </view>
      <view class="field">
        <text class="field__label">{{ $t("delivery.freeThreshold") }}</text>
        <input maxlength="10" v-model="form.freeThreshold" class="field__input sh-num" type="digit" />
        <text class="sh-hint">{{ $t("delivery.freeHint") }}</text>
      </view>

      <view class="sh-btn sh-btn--soft save" @tap="saveRule">{{ $t("common.save") }}</view>
    </view>

    <view class="list-head sh-row sh-row--between sh-row--baseline">
      <text class="txt-title">{{ $t("delivery.pending") }}</text>
      <text class="sh-muted sh-num">{{ total }}</text>
    </view>

    <sh-empty v-if="!orders.length" :pending="!loaded" :failed="failed" @retry="load" :text='$t("delivery.empty")'></sh-empty>

    <view v-for="o in orders" :key="o.orderNo" class="sh-row sh-card row sh-mb-sm">
      <view class="sh-fill">
        <!--
          **送到哪里、找谁、打哪个号** —— 这一页在这之前只有单号和金额，
          配送员拿着它出不了门。自送单的手机号后端给的是完整号（其余履约方式脱敏），
          点一下直接拨：站在楼下找不到人时，多一步操作就是多一次白跑。
        -->
        <text class="txt-strong row__buyer">{{ o.receiver?.name || o.buyerNickname || "—" }}</text>
        <text v-if="o.receiver?.address" class="txt-body row__addr">{{ o.receiver.address }}</text>
        <text v-else class="txt-body row__addr txt-quiet">{{ $t("delivery.noAddress") }}</text>
        <view class="row__sub sh-row">
          <text class="sh-muted sh-num">{{ o.orderNo }}</text>
          <text v-if="o.receiver?.phone" class="txt-strong row__tel sh-num txt-primary" @tap="call(o)">
            {{ o.receiver.phone }}
          </text>
        </view>
      </view>
      <!--
        配送员拿到的是**裁剪档**（后端 CourierOrderVO，无金额、无核销码）。
        所以这里按字段有无渲染，而不是按角色判 —— 少一处判断就少一处会漂的地方。
      -->
      <text v-if="o.amount" class="txt-price sh-num">
        {{ money(o.amount.payableMinor, o.amount.currency) }}
      </text>
      <text class="sh-btn sh-btn--sm btn" @tap="delivered(o)">{{ $t("order.delivered") }}</text>
    </view>

    <text v-if="orders.length && orders.length < total" class="sh-link more" @tap="loadOrders(true)">{{ $t("common.loadMore") }}</text>

    <text class="tip sh-hint">{{ $t("delivery.noRiderHint") }}</text>
  </sh-scaffold>
</template>

<style scoped>
.more {
  display: block;
  padding: 24rpx 0;
  text-align: center;
}
.save {
  margin-top: 24rpx;
}
.list-head {
  margin: 0 8rpx;
}
.row {
  gap: 20rpx;
}

.row__buyer {
  display: block;
}
.row__addr {
  display: block;
  margin-top: 4rpx;
}
.row__sub {
  margin-top: 8rpx;
}

.btn {

  padding: 16rpx 28rpx;

}
.tip {
  margin: 0 8rpx;
}
</style>
