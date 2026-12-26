<script setup lang="ts">
// 列表末尾那一行：加载更多 / 加载中 / 没取到可重试 / 到头了。
//
// 触底会自动翻，这一行是给触底不灵的时候留的（列表不满一屏、放在弹层里），
// 也是翻页失败唯一看得见的地方。状态接 `@ai-shop/ui/pager` 的 hasMore / loading / moreFailed。
withDefaults(
  defineProps<{
    hasMore: boolean;
    loading?: boolean;
    failed?: boolean;
    /** 到头了说的话。不给就什么都不画 */
    end?: string;
  }>(),
  { loading: false, failed: false, end: "" },
);
defineEmits<{ more: [] }>();
</script>

<template>
  <view v-if="hasMore || end" class="sh-center foot">
    <text v-if="!hasMore" class="txt-caption">{{ end }}</text>
    <text v-else-if="loading" class="txt-caption">{{ $t("common.loading") }}</text>
    <sh-empty v-else-if="failed" line failed @retry="$emit('more')"></sh-empty>
    <text v-else class="sh-link" @tap="$emit('more')">{{ $t("common.loadMore") }}</text>
  </view>
</template>

<style scoped>
.foot {
  padding: 24rpx 0;
}
</style>
