<script setup lang="ts">
// 搜索：商品 + 门店两个结果域。
// 两者分 tab 而不是混排 —— 用户搜「理发」既可能想找服务商品，也可能想找那家店，
// 混排会让两类结果互相挤掉，分开各自完整展示更好用。
// 店铺结果的单位是**门店**（TDD-C端门店化与门店门户）：同一主体的几家店各一行、叫门店名。
import { computed, ref } from "vue";
import { onLoad, onReachBottom } from "@dcloudio/uni-app";
import { api } from "@/api";
import { useCartStore } from "@/stores/cart";
import { useLocationStore } from "@/stores/location";
import { useUserStore } from "@/stores/user";
import { GOODS_COVER_FALLBACK, ROUTES, STORAGE } from "@shared/utils/constants";
import { goodsUrl } from "@/shared/goods-route";
import { firstBuyableSku } from "@shared/utils/goods";
import { flyToCart, tapPoint } from "@/shared/fly";
import type { Goods, StoreCard } from "@shared/types";

const cart = useCartStore();
const location = useLocationStore();
const user = useUserStore();

const keyword = ref("");
const tab = ref<"goods" | "merchants">("goods");
const goods = ref<Goods[]>([]);
const merchants = ref<StoreCard[]>([]);
/** 两个域各翻各的页。页签上的数用总数，不是已加载的条数 */
const PAGE = 20;
const goodsTotal = ref(0);
const goodsPage = ref(1);
const storesTotal = ref(0);
const storesPage = ref(1);
/** 命中的里有几家是「我的店」（一次给全），附近的店从它后面接着排 */
const mineHits = ref(0);
const loadingMore = ref(false);
const hasMore = computed(() => (tab.value === "goods"
  ? goods.value.length < goodsTotal.value
  : merchants.value.length - mineHits.value < storesTotal.value));
/** 当前这批结果是按哪个词搜的。输入框里可能已经改了字、还没按搜索 */
let searchedFor = "";
const searched = ref(false);
const loaded = ref(false);
let searchGeneration = 0;
const history = ref<string[]>([]);

const HISTORY_MAX = 10;

const empty = computed(
  () => searched.value && !goods.value.length && !merchants.value.length,
);

function loadHistory() {
  history.value = (uni.getStorageSync(STORAGE.searchHistory) as string[]) || [];
}

function pushHistory(k: string) {
  const next = [k, ...history.value.filter((x) => x !== k)].slice(
    0,
    HISTORY_MAX,
  );
  history.value = next;
  uni.setStorageSync(STORAGE.searchHistory, next);
}

function clearHistory() {
  history.value = [];
  uni.removeStorageSync(STORAGE.searchHistory);
}

/** 这次没取到。**与「确定为空」是两件事** —— 网络不通时不该显示「还没有…」 */
const failed = ref(false);

async function search(k = keyword.value) {
  const q = k.trim();
  if (!q) return;
  const generation = ++searchGeneration;
  loaded.value = false;
  failed.value = false;
  searched.value = true;
  goods.value = [];
  merchants.value = [];
  goodsTotal.value = storesTotal.value = mineHits.value = 0;
  loadingMore.value = false;
  searchedFor = q;
  keyword.value = q;
  pushHistory(q);
  // 两个域并行查，切 tab 时不用再等
  let g, m;
  // 距离按「现在在哪儿逛」算（主动切的位置 > 生效地址 > 定位，见 browsePointE6）——
  // 原来只读 active，临时切了位置搜门店还按旧地址排距离
  const point = location.browsePointE6 ?? {};
  try {
    /*
     * 门店两段合起来搜：「附近」接口会去掉「我的店」已有的（那是店铺页去重用的），
     * 只查它的话，他常去的那家店恰恰搜不到。所以我的店按名字在端上筛一遍，排在前面。
     */
    const [gr, mine, near] = await Promise.all([
      api.goodsList({ keyword: q, page: 1, size: PAGE }),
      user.isLogin ? api.myStores(point) : Promise.resolve([] as StoreCard[]),
      api.storeNearby({ ...point, keyword: q, page: 1, size: PAGE }),
    ]);
    if (generation !== searchGeneration) return;
    const k2 = q.toLowerCase();
    g = gr;
    const hits = mine.filter((s) => s.storeName.toLowerCase().includes(k2));
    m = [...hits, ...near.records];
    mineHits.value = hits.length;
    goodsTotal.value = gr.total;
    storesTotal.value = near.total;
    goodsPage.value = storesPage.value = 1;
    failed.value = false;
  } catch {
    if (generation !== searchGeneration) return;
    // 搜挂了与「这个词搜不到东西」是两件事：后者该换个词，前者该重试。
    // 此前两者都显示「没有找到相关商品」，而用户会以为自己搜错了
    failed.value = true;
    searched.value = true;
    loaded.value = true;
    return;
  }
  goods.value = g.records;
  merchants.value = m;
  searched.value = true;
  loaded.value = true;
  // 哪边有结果就默认停在哪边，避免用户搜到了却看见一个空 tab
  if (!g.records.length && m.length) tab.value = "merchants";
  else tab.value = "goods";
}

/** 触底接着翻当前页签那一域 */
async function more() {
  if (!loaded.value || loadingMore.value || !hasMore.value) return;
  const generation = searchGeneration;
  loadingMore.value = true;
  try {
    if (tab.value === "goods") {
      const res = await api.goodsList({ keyword: searchedFor, page: goodsPage.value + 1, size: PAGE });
      if (generation !== searchGeneration) return;
      goods.value = [...goods.value, ...res.records];
      goodsTotal.value = res.total;
      goodsPage.value += 1;
    } else {
      const res = await api.storeNearby({
        ...(location.browsePointE6 ?? {}), keyword: searchedFor, page: storesPage.value + 1, size: PAGE,
      });
      if (generation !== searchGeneration) return;
      merchants.value = [...merchants.value, ...res.records];
      storesTotal.value = res.total;
      storesPage.value += 1;
    }
  } catch (e) {
    if (generation === searchGeneration) uni.showToast({ title: (e as Error).message, icon: "none" });
  } finally {
    if (generation === searchGeneration) loadingMore.value = false;
  }
}
onReachBottom(() => { void more(); });

function openGoods(g: Goods) {
  uni.navigateTo({ url: goodsUrl(g) });
}

function openStore(s: StoreCard) {
  uni.navigateTo({ url: `${ROUTES.store}?no=${s.storeNo}&from=SEARCH` });
}

async function add(g: Goods, e: unknown) {
  try {
    await cart.add(g.goodsNo, firstBuyableSku(g).skuNo, 1, g.store?.storeNo);
    const p = tapPoint(e as Parameters<typeof tapPoint>[0]);
    flyToCart(p.x, p.y, g.cover || GOODS_COVER_FALLBACK);
  } catch (err) {
    uni.showToast({ title: (err as Error).message, icon: "none" });
  }
}

onLoad((q) => {
  loadHistory();
  const k = (q?.keyword as string) || "";
  if (k) search(decodeURIComponent(k));
});
</script>

<template>
  <sh-scaffold title-key="search.title">
    <!-- 搜索框 -->
    <view class="searchbar sh-row">
      <input
        maxlength="32"
        v-model="keyword"
        class="txt-body searchbar__input sh-fill"
        :placeholder="$t('search.placeholder')"
        confirm-type="search"
        focus
        @confirm="search()"
      />
      <view class="txt-strong searchbar__btn" @tap="search()">{{ $t("search.go") }}</view>
    </view>

    <!-- 搜索历史 -->
    <view v-if="!searched && history.length" class="sh-block">
      <view class="sh-block__head hist__head">
        <text class="sh-muted">{{ $t("search.history") }}</text>
        <text class="sh-link hist__clear" @tap="clearHistory">{{
          $t("search.clear")
        }}</text>
      </view>
      <view class="hist__list sh-wrap">
        <text
          v-for="h in history"
          :key="h"
          class="txt-caption sh-chip hist__item"
          @tap="search(h)"
        >
          {{ h }}
        </text>
      </view>
    </view>

    <!-- 结果 -->
    <view v-if="searched" class="sh-block">
      <view class="sh-block__head sh-block__head--tabs">
        <sh-tabs
          :items="[
            {
              key: 'goods',
              label: String($t('search.goodsTab', { n: goodsTotal })),
            },
            {
              key: 'merchants',
              label: String($t('search.merchantTab', { n: mineHits + storesTotal })),
            },
          ]"
          :active="tab"
          @change="(k: string) => (tab = k as typeof tab)"
        ></sh-tabs>
      </view>

      <template v-if="tab === 'goods'">
        <biz-goods-card
          v-for="g in goods"
          :key="g.goodsNo"
          :goods="g"
          @add="add(g, $event)"
          @tap="openGoods(g)"
        ></biz-goods-card>
        <sh-empty
          bare
          v-if="loaded && !empty && !goods.length && !failed"
          :text="$t('search.noGoods')"
        ></sh-empty>
      </template>

      <template v-else>
        <biz-store-row
          v-for="s in merchants"
          :key="s.storeNo"
          :store="s"
          @tap="openStore(s)"
        ></biz-store-row>
        <sh-empty
          bare
          v-if="loaded && !empty && !merchants.length && !failed"
          :text="$t('search.noMerchant')"
        ></sh-empty>
      </template>

      <text v-if="loaded && !failed && hasMore" class="sh-link more" @tap="more">{{ $t("common.loadMore") }}</text>

      <sh-empty
        bare
        v-if="!loaded || empty || failed"
        :pending="!loaded"
          :failed="failed"
          @retry="() => search()"
        :text="$t('search.nothing', { k: keyword })"
      ></sh-empty>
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
.searchbar__input {
  background: var(--sh-surface);
  border-radius: 9999px;
  padding: 24rpx 32rpx;
}
.searchbar__btn {
  flex: 0 0 auto;
  padding: 24rpx 40rpx;
  border-radius: 9999px;
  background: var(--sh-primary);
  color: var(--sh-on-primary);
}
.block {
  margin-top: 24rpx;
}
/* 布局由 .sh-block__head 给，这里只补「清空」右对齐 */
.hist__head {
  align-items: center;
  justify-content: space-between;
}
.hist__list {
  gap: 16rpx;
  /* 块本身只管上下留白，横向由内容自己给 */
  padding: 0 24rpx;
  margin-top: 20rpx;
}
.hist__item {
  padding: 12rpx 24rpx;
}
</style>
