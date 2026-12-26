<script setup lang="ts">
// 商家详情：头部（谁 · 范围 · 三个数）→ 在售商品（两列）/ 全部评价。
// 一期平台方是唯一入驻方，页面照样按「多商家」写 —— 二期开放入驻只是数据变多。
//
// 2026-09-19 收过一轮：头部去掉了「企业商家」类型标、入驻时间、「新评价权重更高」那句依据，
// 以及零评价时一排 5.0 的分维度分（那是默认值，不是评出来的）。
// 留下的都回答「这家店能不能买、靠不靠谱」。
import { computed, ref } from "vue";
import { useI18n } from "vue-i18n";
import { onLoad, onReachBottom, onShareAppMessage, onShareTimeline } from "@dcloudio/uni-app";
import { api } from "@/api";
import { useCartStore } from "@/stores/cart";
import { useUserStore } from "@/stores/user";
import { ROUTES } from "@shared/utils/constants";
import { firstBuyableSku } from "@shared/utils/goods";
import { flyToCart, tapPoint } from "@/shared/fly";
import { buildShareMessage, buildShareTimeline, shareImageUrl } from "@shared/ports/share";
import type { Goods, Merchant, Review } from "@shared/types";

const { t } = useI18n();
const cart = useCartStore();
const user = useUserStore();
const merchant = ref<Merchant | null>(null);
const goods = ref<Goods[]>([]);
const reviews = ref<Review[]>([]);
/** 商品有总数；评价接口不给，一页给满了就当还有 */
const PAGE = 20;
const goodsTotal = ref(0);
const goodsPage = ref(1);
const reviewsPage = ref(1);
const reviewsMore = ref(false);
const loadingMore = ref(false);
const hasMore = computed(() => (tab.value === "goods" ? goods.value.length < goodsTotal.value : reviewsMore.value));
const tab = ref<"goods" | "reviews">("goods");

/** 首屏到过没有。**不是 `loading`** —— 那个含下拉刷新，刷新时把列表换成空态是另一个 bug */
const loaded = ref(false);
/** 这次没取到。**与「确定为空」是两件事** —— 网络不通时不该显示「还没有…」 */
const failed = ref(false);

async function load(merchantNo: string) {
  try {
    const [m, g, r] = await Promise.all([
      api.merchantDetail(merchantNo),
      api.goodsList({ merchantNo, page: 1, size: PAGE }),
      api.reviewList({ merchantNo, page: 1, size: PAGE }),
    ]);
    merchant.value = m;
    goods.value = g.records;
    reviews.value = r;
    goodsTotal.value = g.total;
    goodsPage.value = reviewsPage.value = 1;
    reviewsMore.value = r.length >= PAGE;
    uni.setNavigationBarTitle({ title: m.name });
    failed.value = false;
  } catch {
    failed.value = true;
  }
  loaded.value = true;
}

async function more() {
  if (loadingMore.value || !hasMore.value) return;
  loadingMore.value = true;
  const merchantNo = currentNo.value;
  try {
    if (tab.value === "goods") {
      const res = await api.goodsList({ merchantNo, page: goodsPage.value + 1, size: PAGE });
      goods.value = [...goods.value, ...res.records];
      goodsTotal.value = res.total;
      goodsPage.value += 1;
    } else {
      const res = await api.reviewList({ merchantNo, page: reviewsPage.value + 1, size: PAGE });
      reviews.value = [...reviews.value, ...res];
      reviewsPage.value += 1;
      reviewsMore.value = res.length >= PAGE;
    }
  } catch (e) {
    uni.showToast({ title: (e as Error).message, icon: "none" });
  } finally {
    loadingMore.value = false;
  }
}
onReachBottom(() => { void more(); });

/**
 * 标签去掉与「自营」标重复的那条 —— 库里有店把「平台自营」也写进了标签，
 * 于是头部同时出现「自营」chip 和「平台自营」chip。
 */
const tags = computed(() => {
  const m = merchant.value;
  if (!m) return [];
  const self = String(t("merchant.selfOperated"));
  return m.tags.filter((tg) => !(m.selfOperated && tg.includes(self)));
});

/**
 * 头部的几个数：评分 · 已售 · 营业时间 · 在售，**有值的才出**，最多三个。
 * - 没人评过写「新店」，不写分：后端对零评价回 5.0，那是默认值；
 * - 已售 0 不出：零销量是劝退信号（与商品卡、详情页同一条规矩；真机上「已售单 0」很扎眼）。
 */
/** 开店天数。当天开的算 1 天 —— 「开店 0 天」读起来像没开 */
function daysSince(ts: number): number {
  return Math.max(1, Math.floor((Date.now() - ts) / 86_400_000) + 1);
}

const stats = computed(() => {
  const m = merchant.value;
  if (!m) return [];
  const all = [
    { k: t("merchant.statRating"), v: m.ratingCount > 0 ? m.rating.toFixed(1) : String(t("shops.newShop")) },
    m.salesCount > 0 ? { k: t("merchant.statSold"), v: String(m.salesCount) } : null,
    m.openHours ? { k: t("merchant.hours"), v: m.openHours } : null,
    /*
     * 在售件数：**用后端给的总数**，不是 `goods.value.length` ——
     * 后者是当前页加载到的条数，分页之后它说的是「第一页有几件」。
     * 一家有 50 件货的店在这里会显示「在售 10」，而那个数看起来完全正常。
     */
    { k: t("merchant.statGoods"), v: String(m.goodsCount) },
    /*
     * 收藏人数（§8.2 批 2）。**0 时不显示** —— 与上面的成交数同一个取向：
     * 这个功能上线至今线上 0 行，「0 人收藏」比不显示更糟。
     *
     * 排在开店天数之前：有人收藏是比「开了多久」更强的社会证明。
     * 下面 slice(0, 3) 会让它挤掉开店天数 —— 没人收藏时自动退回原来那三格。
     */
    (m.favoriteCount ?? 0) > 0
      ? { k: t("merchant.statFavorited"), v: String(m.favoriteCount) }
      : null,
    /*
     * 开店时长（§7.4）。**这是可核验的真实数**，与成交数不同：
     * 线上真实成交是个位数，显示出来是在自曝冷启动；而「开店多久」
     * 同样真实、同样是买家关心的（这家店是不是刚冒出来的），却不会因为数小变成反效果。
     */
    m.joinedAt ? { k: t("merchant.statDays"), v: String(daysSince(m.joinedAt)) } : null,
  ];
  return all.filter((x): x is { k: string; v: string } => x !== null).slice(0, 3);
});

function openGoods(g: Goods) {
  uni.navigateTo({ url: `${ROUTES.goods}?goodsNo=${g.goodsNo}` });
}

async function add(g: Goods, e: unknown) {
  try {
    await cart.add(g.goodsNo, firstBuyableSku(g).skuNo, 1, g.store?.storeNo);
    const p = tapPoint(e as Parameters<typeof tapPoint>[0]);
    flyToCart(p.x, p.y, g.cover);
  } catch (err) {
    uni.showToast({ title: (err as Error).message, icon: "none" });
  }
}

async function like(r: Review) {
  const updated = await api.toggleReviewLike(r.reviewNo);
  const i = reviews.value.findIndex((x) => x.reviewNo === r.reviewNo);
  if (i >= 0) reviews.value[i] = updated;
}

const currentNo = ref("");

onLoad((q) => {
  const no = (q?.merchantNo as string) || "";
  currentNo.value = no;
  if (no) load(no);
});

/*
 * 分享商家。**门店主页有这个、商家页此前没有** —— 而分享商家是 C-ST-05，
 * 与扫码同属 ADR-004 的主获客路径。
 *
 * 落点给门店主页而不是本页：门店主页是为「老客直达下单」设计的
 * （第一屏是常买、有再来一单），商家页是介绍页。把人分享到介绍页，
 * 他还要多点一次才能买。
 *
 * `merchantNo` 必须带上，否则进店归因断掉、费率分档判不出来（ADR-004 §5.4）。
 */
onShareAppMessage(() =>
  buildShareMessage({
    title: merchant.value?.name ?? "",
    path: `${ROUTES.store}?from=SHARE`,
    merchantNo: currentNo.value,
  }),
);

/* 分享到朋友圈。与门店页同一条：朋友圈只吃 query，path 会被忽略 */
onShareTimeline(() =>
  buildShareTimeline({
    title: merchant.value?.name ?? "",
    path: ROUTES.store,
    params: "from=SHARE",
    imageUrl: shareImageUrl(merchant.value?.logo),
    merchantNo: currentNo.value,
    inviterNo: user.user?.cUserNo,
  }),
);
</script>

<template>
  <sh-scaffold v-if="merchant">
    <biz-single-page-tip></biz-single-page-tip>
    <!-- 商家头部：谁（头像 · 自营 · 店名 · 认证）→ 能不能卖给我（范围 + 标签）→ 三个数 -->
    <view class="sh-card head">
      <view class="head__top sh-row">
        <biz-shop-avatar :name="merchant.name" :logo="merchant.logo" :self-operated="merchant.selfOperated" :size="128"></biz-shop-avatar>
        <view class="sh-fill head__who">
          <view class="head__title sh-row">
            <!-- 自营标（电商法 §37），放店名前：「谁在卖」先于店名 -->
            <text v-if="merchant.selfOperated" class="sh-chip sh-chip--primary tiny">{{ $t("merchant.selfOperated") }}</text>
            <text class="txt-title head__name">{{ merchant.name }}</text>
            <sh-icon v-if="merchant.verified" name="verified" :size="32" color="var(--sh-primary)"></sh-icon>
          </view>
          <text v-if="merchant.desc" class="txt-caption txt-quiet head__desc">{{ merchant.desc }}</text>
        </view>
        <!--
          分享（§3.2）。与门店页同一条理由：此前只能从右上角「···」转发，H5 上没有出口。
          路径与 `onShareAppMessage` 用同一份（带 `from=SHARE`），两处不一致的话
          同一次分享按哪个入口走会算成两种来源。
        -->
        <biz-share-act
          :path="`${ROUTES.store}?from=SHARE`"
          :inviter-no="user.user?.cUserNo"
          :merchant-no="currentNo"
        ></biz-share-act>
      </view>

      <view v-if="merchant.serviceScope || tags.length" class="tags sh-wrap">
        <!-- 经营范围排在自定义标签之前：它不是修饰词，是**这家店的货能不能卖给我** -->
        <!-- serviceScope 已废弃（ADR-013 起销售范围在商品上），接口不再给 —— 没有就不画，
             否则真机上露出的是词条键「serviceScope.undefined」 -->
        <text v-if="merchant.serviceScope" class="sh-chip sh-chip--primary">{{ $t(`serviceScope.${merchant.serviceScope}`) }}</text>
        <text v-for="tg in tags" :key="tg" class="sh-chip sh-chip--primary">{{ tg }}</text>
      </view>

      <view class="stats">
        <view v-for="st in stats" :key="st.k" class="sh-fill stat">
          <text class="txt-title stat__v sh-num">{{ st.v }}</text>
          <text class="txt-caption txt-quiet stat__k">{{ st.k }}</text>
        </view>
      </view>

      <!-- 分维度分只在真有人评过时出：零评价时后端给的是一排默认 5.0 -->
      <text v-if="merchant.ratingCount > 0" class="txt-caption txt-quiet head__dims sh-num">
        {{ $t("merchant.dim.goods") }} {{ merchant.scores.goods.toFixed(1) }} ·
        {{ $t("merchant.dim.service") }} {{ merchant.scores.service.toFixed(1) }} ·
        {{ $t("merchant.dim.speed") }} {{ merchant.scores.speed.toFixed(1) }}
      </text>
      <view v-if="merchant.address" class="fact sh-row sh-row--top">
        <sh-icon name="pin" :size="28" color="var(--sh-sub)"></sh-icon>
        <text class="txt-caption txt-quiet sh-fill">{{ merchant.address }}</text>
      </view>
    </view>

    <!-- 领券（优惠券全链路梳理 批 1）：这家店能领的券与平台券。没有就整条不出 -->
    <biz-coupon-strip :merchant-no="merchant.merchantNo"></biz-coupon-strip>

    <!-- 商品 / 评价：切换本身就是标题，收进块内 -->
    <view class="sh-block">
      <view class="sh-block__head sh-block__head--tabs">
        <sh-tabs
          :items="[
            {
              key: 'goods',
              label: String($t('merchant.goodsTab', { n: goodsTotal })),
            },
            {
              key: 'reviews',
              label: String($t('merchant.reviewTab', { n: reviewsMore ? `${reviews.length}+` : reviews.length })),
            },
          ]"
          :active="tab"
          @change="(k: string) => (tab = k as typeof tab)"
        ></sh-tabs>
      </view>

      <!-- 两列网格：在一家店里逛，每张卡再写一遍店名是纯重复 -->
      <view v-if="tab === 'goods'" class="grid">
        <biz-goods-tile
          v-for="g in goods"
          :key="g.goodsNo"
          :goods="g"
          @add="add(g, $event)"
          @tap="openGoods(g)"
        ></biz-goods-tile>
      </view>

      <template v-else>
        <biz-review
          v-for="r in reviews"
          :key="r.reviewNo"
          :review="r"
          @like="like(r)"
        ></biz-review>
        <sh-empty
          bare
          v-if="!reviews.length" :pending="!loaded" :failed="failed" @retry='() => load(currentNo)'
          :text="$t('common.empty')"
        ></sh-empty>
      </template>
      <text v-if="hasMore" class="sh-link more" @tap="more">{{ $t("common.loadMore") }}</text>
    </view>
    <!--
      悬浮购物车入口。**这三页此前加完购就没有下文** —— 不是 tab 页、没有操作条，
      屏幕上再没有任何东西提到购物车。它同时是飞入动效的落点（见组件注释）。
    -->
    <biz-cart-fab></biz-cart-fab>
  </sh-scaffold>
</template>

<style scoped>
.more {
  display: block;
  padding: 24rpx 0;
  text-align: center;
}
.head__top {
  gap: 24rpx;
}
.head__who {
  min-width: 0;
}
.head__title {
  gap: 12rpx;
}
.head__name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.head__desc {
  display: block;
  margin-top: 8rpx;
}
.tiny {
  flex-shrink: 0;
  padding: 4rpx 16rpx;
}
.tags {
  margin-top: 24rpx;
}
/* 三个数：一道细线隔开，等分三栏 */
.stats {
  display: flex;
  margin-top: 24rpx;
  padding-top: 24rpx;
  border-top: 2rpx solid var(--sh-faint);
}
.stat {
  text-align: center;
}
.stat__v {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.stat__k {
  display: block;
  margin-top: 4rpx;
}
.head__dims {
  display: block;
  margin-top: 16rpx;
  text-align: center;
}
.fact {
  gap: 8rpx;
  margin-top: 20rpx;
}
/* 网格在白块里：两列，块本身的左右留白给网格 */
.grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16rpx;
  padding: 0 24rpx;
}
</style>
