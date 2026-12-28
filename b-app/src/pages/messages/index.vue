<script setup lang="ts">
// 商家消息中心（TDD-通知与消息推送 §二期）。
// 收的是「必须有人看见」的经营事件：新订单、售后申请、新评价/差评。
// 布局与 C 端同源 —— 消息中心不该有两套交互记忆。
import { computed, ref } from "vue";
import { onShow } from "@dcloudio/uni-app";
import { api } from "@/api";
import { ROUTES } from "@/shared/nav";
import { useMerchantStore } from "@/stores/merchant";
import { datetime } from "@shared/utils/format";
import type { Message } from "@shared/types";

const TABS = [{ key: "pending" }, { key: "progress" }, { key: "all" }];

const tab = ref("pending");
const merchant = useMerchantStore();
const messages = ref<Message[]>([]);
const pendingTotal = ref(0);
const loaded = ref(false);

const shown = computed(() => {
  if (tab.value === "pending") return messages.value.filter((m) => m.actionPending);
  if (tab.value === "progress") return messages.value.filter((m) => m.type === "TRADE" && !m.actionPending);
  return messages.value;
});
const unread = computed(() => messages.value.filter((m) => !m.read).length);

/** 这次没取到。**与「确定为空」是两件事** —— 网络不通时不该显示「还没有…」 */
const failed = ref(false);

async function load() {
  try {
    await merchant.ensureScope();
    messages.value = await api.mMessageList();
    pendingTotal.value = merchant.can("biz:aftersale")
      ? (await api.mAfterSaleWorklist({ pending: true, page: 1, size: 1 })).total : 0;
    failed.value = false;
  } catch {
    failed.value = true;
  }
  loaded.value = true;
}

async function open(m: Message) {
  if (!m.read) {
    await api.mMessageRead(m.messageNo);
    m.read = true;
  }
  if (m.link && merchant.allowsLink(m.link)) uni.navigateTo({ url: m.link });
}

async function readAll() {
  if (!unread.value) return;
  await api.mMessageReadAll();
  await load();
}

onShow(load);

function openPending() {
  uni.navigateTo({ url: ROUTES.afterSale });
}
</script>

<template>
  <sh-scaffold title-key="message.title">
    <view class="head sh-row">
      <sh-tabs
        class="sh-fill"
        :items="TABS.map((t) => ({ key: t.key, label: String($t(`message.tab.${t.key}`)) +
          (t.key === 'pending' ? ` (${pendingTotal})` : '') }))"
        :active="tab"
        @change="(k: string) => (tab = k as typeof tab)"
      ></sh-tabs>
      <text v-if="unread" class="sh-link readall" @tap="readAll">{{ $t("message.readAll") }}</text>
    </view>

    <view v-if="tab === 'pending' && pendingTotal && merchant.can('biz:aftersale')"
      class="sh-card sh-mt-sm sh-row sh-row--between" @tap="openPending">
      <text class="txt-strong is-danger">{{ $t('message.pendingAfterSale', { n: pendingTotal }) }}</text>
      <sh-go :text="String($t('message.view'))"></sh-go>
    </view>

    <view v-for="m in shown" :key="m.messageNo" class="sh-card msg" @tap="open(m)">
      <view class="msg__dot" :class="{ 'is-unread': !m.read }" />
      <view class="sh-fill">
        <view class="msg__top sh-row sh-row--between sh-row--baseline">
          <text class="txt-body msg__title" :class="{ 'is-unread': !m.read }">{{ m.title }}</text>
          <text class="txt-caption msg__at sh-num">{{ datetime(m.at) }}</text>
        </view>
        <text class="txt-caption msg__body">{{ m.body }}</text>
        <sh-go v-if="m.link && merchant.allowsLink(m.link)" class="msg__more" :text="String($t('message.view'))"></sh-go>
      </view>
    </view>

    <sh-empty bare v-if="!shown.length" :pending="!loaded" :failed="failed" @retry="load" :text='$t("message.empty")'></sh-empty>
  </sh-scaffold>
</template>

<style scoped>


.readall {
  flex-shrink: 0;
}
/* 面色 / 圆角 / 内边距全交给 `.sh-card` —— 此前这三行是把它照抄了一遍。
   内边距因此从 28rpx 变成 B 端的密度档 24rpx（`--sh-pad-card`），差 2px：
   **这正是密度变量存在的意义** —— 各页各写一个数，调密度时就得逐页找。 */
.msg {
  display: flex;
  gap: 16rpx;
}
.msg__dot {
  width: 14rpx;
  height: 14rpx;
  border-radius: 9999px;
  background: transparent;
  margin-top: 12rpx;
  flex-shrink: 0;
}
.msg__dot.is-unread {
  background: var(--sh-danger);
}

.msg__top {
  gap: 20rpx;
}
.msg__title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.msg__at {
  flex-shrink: 0;
}
.msg__body {
  display: block;
  margin-top: 12rpx;
}
/* 字号与颜色由 `sh-go` 给 */
.msg__more {
  display: flex;
  margin-top: 16rpx;
}
</style>
