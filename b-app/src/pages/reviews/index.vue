<script setup lang="ts">
import { useMerchantStore } from "@/stores/merchant";

const merchant = useMerchantStore();
// 评价与回复（B-11.7）。
//
// 排序：**未回复的排前面**。商家进来是为了「把该回的回掉」，不是为了翻阅历史 ——
// 按时间倒序会让三条未回复的差评沉在十条好评下面。
import { computed, ref } from "vue";
import { onHide, onShow, onUnload } from "@dcloudio/uni-app";
import { useI18n } from "vue-i18n";
import { api } from "@/api";
import { askMchSubscribe } from "@/shared/mch-subscribe";
import { datetime } from "@shared/utils/datetime";
import { REVIEW_RULES } from "@shared/utils/constants";
import type { Review } from "@shared/types";

const { t } = useI18n();

const list = ref<Review[]>([]);
const replying = ref("");
/** 正在申诉的评价号 —— 展开理由输入框 */
const appealing = ref("");
const appealText = ref("");
const text = ref("");
const busy = ref(false);

const sorted = computed(() =>
  [...list.value].sort((a, b) => {
    const ar = a.reply ? 1 : 0;
    const br = b.reply ? 1 : 0;
    if (ar !== br) return ar - br; // 未回复优先
    return b.createdAt - a.createdAt;
  }),
);

const pending = computed(() => list.value.filter((r) => !r.reply).length);

/** 首屏到过没有。**不是 `loading`** —— 那个含下拉刷新，刷新时把列表换成空态是另一个 bug */
const loaded = ref(false);
/** 这次没取到。**与「确定为空」是两件事** —— 网络不通时不该显示「还没有…」 */
const failed = ref(false);

const PAGE = 50;
let requestSerial = 0;

/**
 * 取全部。先出第一页，余下的接着取完：「未回复的排前面」与待回复数都要看过每一条才算得对，
 * 等人滚到底再取的话，第 51 条之后没回的差评，这一页会说「都回完了」。
 */
async function load() {
  const serial = ++requestSerial;
  replying.value = "";
  text.value = "";
  let all: Review[] = [];
  try {
    for (let page = 1; ; page++) {
      const rows = await api.mReviewList({ page, size: PAGE });
      if (serial !== requestSerial) return;
      all = [...all, ...rows];
      // 首屏先出；后面几页攒着，列表不会比原来短
      if (page === 1 && !loaded.value) list.value = all;
      loaded.value = true;
      if (rows.length < PAGE) break;
    }
    list.value = all;
    failed.value = false;
  } catch {
    if (serial !== requestSerial) return;
    // 后面几页没取到：已有的照列，但要说一声，不然「待回复」的数是少的
    if (all.length > list.value.length) list.value = all;
    if (all.length) uni.showToast({ title: String(t("common.loadFailed")), icon: "none" });
    failed.value = true;
  }
  loaded.value = true;
}
onHide(() => { requestSerial++; });
onUnload(() => { requestSerial++; });

/**
 * **回复只有一次**，所以这里不回填旧文案 —— 回填等于暗示「可以改」。
 *
 * 后端 `reply()` 明确拒绝第二次（CONFLICT，理由是「回复是公开表态，
 * 反复改会变成评论区里来回改口」）。而这一页原先给已回复的评价挂了个
 * 「修改回复」，点进去还把原文填好，写完发出去只得到一句
 * **「资源冲突，请刷新后重试」** —— 刷新一百次也一样，那条路本来就不通。
 */
function startReply(r: Review) {
  replying.value = r.reviewNo;
  text.value = "";
}

async function submit(r: Review) {
  if (!text.value.trim() || busy.value) return;
  // 小程序里顺带攒订阅额度（TDD-微信订阅消息优先 AC8）
  askMchSubscribe();
  busy.value = true;
  try {
    await api.mReplyReview(r.reviewNo, text.value.trim());
    uni.showToast({ title: t("reviews.replied"), icon: "none" });
    await load();
  } catch (e) {
    uni.showToast({ title: (e as Error).message, icon: "none" });
  } finally {
    busy.value = false;
  }
}

/**
 * 申诉差评（B-9.4）。**只有低分能申诉**，规则在契约层强制，这里只做入口可见性 ——
 * 按钮都不显示，比点了才报错好。
 */
const canAppeal = (r: Review) => r.rating <= REVIEW_RULES.appealMaxRating && !r.appeal;

async function submitAppeal(r: Review) {
  if (!appealText.value.trim()) {
    uni.showToast({ title: t("reviews.appealNeedReason"), icon: "none" });
    return;
  }
  try {
    await api.mAppealReview(r.reviewNo, appealText.value.trim());
    appealing.value = "";
    appealText.value = "";
    uni.showToast({ title: t("reviews.appealed"), icon: "none" });
    await load();
  } catch (e) {
    uni.showToast({ title: (e as Error).message, icon: "none" });
  }
}

onShow(load);
</script>

<template>
  <sh-scaffold title-key="reviews.title" :denied="!merchant.can('biz:review')">
    <view class="head sh-row sh-row--between">
      <text class="txt-display">{{ $t("reviews.title") }}</text>
      <text v-if="pending" class="sh-chip sh-chip--warning">
        {{ $t("reviews.pending", { n: pending }) }}
      </text>
    </view>

    <sh-empty v-if="!list.length" :pending="!loaded" :failed="failed" @retry="load" :text='$t("reviews.empty")'></sh-empty>

    <view v-for="r in sorted" :key="r.reviewNo" class="sh-card sh-mt-sm">
      <view class="item__head sh-row sh-row--between">
        <text class="txt-strong">{{ r.avatar }} {{ r.nickname }}</text>
        <!-- single-review：这是**某个人给的星数**，不是聚合评分，不需要 ratingCount 护栏 -->
        <sh-rating :value="r.rating" :size="24"></sh-rating>
      </view>
      <text class="txt-caption sh-muted item__meta">{{ r.spec }} · {{ datetime(r.createdAt) }}</text>

      <!-- 三维度（B-9.3）：只看总分看不出「货好但送得慢」，而那正是能改的部分。
           老评价没有维度分，不显示这一行而不是显示三个 0 -->
      <view v-if="r.scores" class="dims">
        <text class="txt-caption dims__i">{{ $t("reviews.dimGoods") }} {{ r.scores.goods }}</text>
        <text class="txt-caption dims__i">{{ $t("reviews.dimFulfill") }} {{ r.scores.fulfillment }}</text>
        <text class="txt-caption dims__i">{{ $t("reviews.dimService") }} {{ r.scores.service }}</text>
      </view>
      <text class="txt-body item__content">{{ r.content }}</text>
      <view v-if="r.images.length" class="imgs">
        <text v-for="(img, i) in r.images" :key="i" class="imgs__i">{{ img }}</text>
      </view>

      <view v-if="r.reply && replying !== r.reviewNo" class="txt-body reply">
        <text class="txt-caption reply__label">{{ $t("reviews.myReply") }}</text>
        <text>{{ r.reply }}</text>
      </view>

      <view class="field" v-if="replying === r.reviewNo">
        <textarea
          v-model="text"
          class="field__area"
          :placeholder="$t('reviews.replyPh')"
          maxlength="100"
        />
        <!-- 「只能发一次」要在他动笔之前说，不是发完之后用一句报错告诉他 -->
        <text class="txt-caption sh-muted once">{{ $t("reviews.replyOnce") }}</text>
        <view class="btns">
          <text class="sh-btn sh-btn--sm sh-btn--muted txt-strong btn" @tap="replying = ''">{{ $t("common.cancel") }}</text>
          <text class="sh-btn sh-btn--sm txt-strong btn" @tap="submit(r)">{{ $t("reviews.submit") }}</text>
        </view>
      </view>
      <!-- 申诉状态：提交后商家能看到进度与裁决说明。
           平台端 P-13.1 的裁决台早就建好了，此前缺的正是这个入口 —— 台子一直空转 -->
      <view v-if="r.appeal" class="appeal" :class="`is-${r.appeal.status}`">
        <text class="txt-caption txt-bold appeal__label">{{ $t(`reviews.appeal${r.appeal.status}`) }}</text>
        <text class="sh-muted">{{ r.appeal.verdict || $t("reviews.appealWaiting") }}</text>
      </view>

      <view class="field" v-if="appealing === r.reviewNo">
        <textarea
          v-model="appealText"
          class="field__area"
          :placeholder="$t('reviews.appealPh')"
          maxlength="120"
        />
        <text class="sh-hint txt-quiet">{{ $t("reviews.appealHint") }}</text>
        <view class="btns">
          <text class="sh-btn sh-btn--sm sh-btn--muted txt-strong btn" @tap="appealing = ''">{{ $t("common.cancel") }}</text>
          <text class="sh-btn sh-btn--sm txt-strong btn" @tap="submitAppeal(r)">{{ $t("reviews.appealSubmit") }}</text>
        </view>
      </view>

      <view v-else-if="replying !== r.reviewNo" class="acts">
        <!-- 已回复的不再给入口：那条路后端是关着的（见 startReply 的注释）。
             上面的「我的回复」块已经把回复内容显示出来了，这里不需要再有按钮 -->
        <text v-if="!r.reply" class="sh-link" @tap="startReply(r)">
          {{ $t("reviews.reply") }}
        </text>
        <text v-if="canAppeal(r)" class="sh-link sh-link--warn" @tap="appealing = r.reviewNo">
          {{ $t("reviews.appeal") }}
        </text>
      </view>
    </view>
  </sh-scaffold>
</template>

<style scoped>
.dims {
  display: flex;
  gap: 16rpx;
  margin-top: 8rpx;
}
.dims__i {
  background: var(--sh-faint);
  padding: 4rpx 12rpx;
  border-radius: 9999px;
}
.appeal {
  margin-top: 16rpx;
  padding: 16rpx 20rpx;
  border-radius: 24rpx;
  background: var(--sh-faint);
}
.appeal.is-UPHELD {
  background: var(--sh-success-tint);
}
.appeal.is-REJECTED {
  background: var(--sh-danger-tint);
}
.appeal__label {
  display: block;
  margin-bottom: 8rpx;
}
.acts {
  display: flex;
  gap: 28rpx;
  margin-top: 16rpx;
}

.item__meta {
  display: block;
  margin-top: 8rpx;
}
.item__content {
  display: block;
  margin-top: 16rpx;
}
.imgs {
  display: flex;
  gap: 12rpx;
  margin-top: 16rpx;
}
.imgs__i {
  width: 110rpx;
  height: 110rpx;
  border-radius: 24rpx;
  background: var(--sh-faint);
  font-size: 48rpx;
  text-align: center;
  line-height: 110rpx;
}
.reply {
  margin-top: 20rpx;
  padding: 20rpx 24rpx;
  border-radius: 24rpx;
  background: var(--sh-faint);
}
.reply__label {
  display: block;
  margin-bottom: 8rpx;
}
.once {
  display: block;
  margin-top: 12rpx;
}
.btns {
  display: flex;
  gap: 16rpx;
  margin-top: 20rpx;
}
.btn {
  flex: 1;
  text-align: center;
  padding: 24rpx 0;
}

.sh-link {
  display: inline-block;
  margin-top: 20rpx;
}
</style>
