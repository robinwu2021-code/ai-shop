<script setup lang="ts">
// 消息中心。
// 三类分 tab 是因为**用户对它们的期待完全不同**：
// 交易类必须看到（到货了要去取），活动类可以错过。混在一起交易消息会被活动消息淹没。
import { computed, ref } from "vue";
import { useConfigStore } from "@/stores/config";
import { onShow } from "@dcloudio/uni-app";
import { api } from "@/api";
import { datetime } from "@shared/utils/format";
import type { Message, MessageType } from "@shared/types";

const TABS: { key: string; type: MessageType | null }[] = [
  { key: "all", type: null },
  { key: "TRADE", type: "TRADE" },
  { key: "MARKETING", type: "MARKETING" },
  { key: "SYSTEM", type: "SYSTEM" },
];

const tab = ref("all");
const config = useConfigStore();
const messages = ref<Message[]>([]);
const loaded = ref(false);

const shown = computed(() => {
  const def = TABS.find((t) => t.key === tab.value);
  return def?.type ? messages.value.filter((m) => m.type === def.type) : messages.value;
});
const unread = computed(() => messages.value.filter((m) => !m.read).length);

/** 这次没取到。**与「确定为空」是两件事** —— 网络不通时不该显示「还没有…」 */
const failed = ref(false);

async function load() {
  try {
    messages.value = await api.messageList();
    failed.value = false;
  } catch {
    failed.value = true;
  }
  loaded.value = true;
}

async function open(m: Message) {
  if (!m.read) messages.value = await api.readMessage(m.messageNo);
  if (m.link && config.allowsLink(m.link)) uni.navigateTo({ url: m.link });
}

async function readAll() {
  if (!unread.value) return;
  messages.value = await api.readAllMessages();
}

onShow(load);
</script>

<template>
  <sh-scaffold title-key="message.title">
    <view class="head sh-row">
      <sh-tabs
        class="sh-fill"
        :items="TABS.map((t) => ({ key: t.key, label: String($t(`message.tab.${t.key}`)) }))"
        :active="tab"
        @change="(k: string) => (tab = k as typeof tab)"
      ></sh-tabs>
      <text v-if="unread" class="sh-link readall" @tap="readAll">{{ $t("message.readAll") }}</text>
    </view>

    <view v-for="m in shown" :key="m.messageNo" class="sh-card msg" @tap="open(m)">
      <view class="msg__dot" :class="{ 'is-unread': !m.read }" />
      <view class="sh-fill">
        <view class="msg__top sh-row sh-row--between sh-row--baseline">
          <text class="txt-body msg__title" :class="{ 'is-unread': !m.read }">{{ m.title }}</text>
          <text class="txt-caption msg__at sh-num">{{ datetime(m.at) }}</text>
        </view>
        <text class="txt-body msg__body">{{ m.body }}</text>
        <text v-if="m.link && config.allowsLink(m.link)" class="txt-caption msg__more">{{ $t("message.view") }}</text>
      </view>
    </view>

    <sh-empty bare v-if="!shown.length" :pending="!loaded" :failed="failed" @retry="load" :text='$t("message.empty")'></sh-empty>
  </sh-scaffold>
</template>

<style scoped>
.head {
  margin-bottom: 24rpx;
}

.readall {
  flex-shrink: 0;
}
/* 面色 / 圆角 / 内边距交给 `.sh-card` —— 此前这三行是把它照抄了一遍。
   内边距因此从 28rpx 变成 C 端的密度档 32rpx（`--sh-pad-card` 没被 C 端覆盖），
   差 2px：**那正是密度变量存在的意义** —— 各页各写一个数，调密度时就得逐页找。 */
.msg {
  display: flex;
  gap: 16rpx;
  margin-bottom: 16rpx;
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
  color: var(--sh-ink);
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
.msg__more {
  display: block;
  color: var(--sh-primary-text);
  margin-top: 16rpx;
}
</style>
