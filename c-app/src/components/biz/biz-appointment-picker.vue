<script setup lang="ts">
/** 选预约时间：先选日期，再选当天的时刻。只列得出来的都能选 */
import { computed, ref } from "vue";
import { dayAt, hourMinuteAt, wallMonthDay } from "@ai-shop/core/datetime";
import { sameChoice, type AppointmentChoice } from "@/shared/appointment-choices";

const props = defineProps<{
  choices: AppointmentChoice[];
  /** 门店时区的偏移（分钟） */
  offset: number;
  selected?: AppointmentChoice;
}>();
const emit = defineEmits<{ pick: [choice: AppointmentChoice] }>();

const tappedDay = ref("");
const days = computed(() => [...new Set(props.choices.map((c) => dayAt(c.at, props.offset)))]);
/** 点过的日期 → 已选时刻那天 → 第一天；前两个可能已经不在列表里 */
const day = computed(() =>
  [tappedDay.value, props.selected ? dayAt(props.selected.at, props.offset) : ""].find((d) => days.value.includes(d))
    ?? days.value[0]);
const times = computed(() => props.choices.filter((c) => dayAt(c.at, props.offset) === day.value).map((choice) => ({
  choice,
  key: choice.slotNo ?? String(choice.at),
  on: sameChoice(choice, props.selected),
  text: [choice.at, choice.endAt].filter((at) => at !== undefined).map((at) => hourMinuteAt(at, props.offset)).join("–"),
})));
</script>

<template>
  <view>
    <text class="sh-muted">{{ $t("goods.pickDate") }}</text>
    <scroll-view class="dates" scroll-x>
      <view v-for="d in days" :key="d" class="sh-seg date" :class="{ 'sh-seg--on': d === day }" @tap="tappedDay = d">
        <text class="txt-bold sh-num">{{ wallMonthDay(d) }}</text>
      </view>
    </scroll-view>

    <text class="sh-muted times-label sh-wrap">{{ $t("goods.pickTime") }}</text>
    <view class="times sh-wrap">
      <view v-for="tm in times" :key="tm.key" class="sh-seg time" :class="{ 'sh-seg--on': tm.on }" @tap="emit('pick', tm.choice)">
        <text class="txt-bold time__t sh-num">{{ tm.text }}</text>
        <text v-if="tm.choice.left !== undefined" class="txt-caption time__left">{{ $t("goods.slotLeft", { n: tm.choice.left }) }}</text>
      </view>
    </view>
  </view>
</template>

<style scoped>
.dates {
  white-space: nowrap;
  margin-top: 16rpx;
}
/* 横滚排里才需要这两条：块本身的形态归 .sh-seg */
.date {
  display: inline-block;
  margin-inline-end: 12rpx;
}
.times-label {
  display: block;
  margin-top: 32rpx;
}
.times {
  gap: 16rpx;
  margin-top: 16rpx;
}
.time {
  text-align: center;
}
.time__t {
  display: block;
}
/* 名额比时刻淡一档，自己声明了颜色，所以选中时要单独反白 */
.time__left {
  display: block;
  margin-top: 2rpx;
}
.sh-seg--on .time__left {
  color: var(--sh-on-primary);
}
</style>
