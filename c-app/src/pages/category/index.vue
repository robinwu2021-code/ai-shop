<script setup lang="ts">
// 分类：三品类切换 + 列表。M0 只做品类维度，三级分类树在 M1 补。
import { ref } from "vue";
import { onReachBottom, onShow } from "@dcloudio/uni-app";
import { api } from "@/api";
import { useCartStore } from "@/stores/cart";
import { useCommunityStore } from "@/stores/community";
import { useLocationStore } from "@/stores/location";
import { GOODS_COVER_FALLBACK, CATEGORY_TYPE, ROUTES } from "@shared/utils/constants";
import { goodsUrl } from "@/shared/goods-route";
import { firstBuyableSku } from "@shared/utils/goods";
import { flyToCart, tapPoint } from "@/shared/fly";
import type { CategoryType, Goods } from "@shared/types";

const cart = useCartStore();
const community = useCommunityStore();
const location = useLocationStore();
const active = ref<CategoryType>(CATEGORY_TYPE.FRESH);
const list = ref<Goods[]>([]);
const total = ref(0);
const page = ref(1);
const loading = ref(false);
let requestSerial = 0;

const tabs = [
  { type: CATEGORY_TYPE.FRESH, key: "fresh" },
  { type: CATEGORY_TYPE.NORMAL, key: "goods" },
  { type: CATEGORY_TYPE.SERVICE, key: "service" },
];
/*
 * 一期分类只留生鲜 / 日用 / 服务这三个「能在楼下买到」的。
 * 虚拟商品和卡券**不做入口，但模型保留**：
 *   · 虚拟商品（话费、会员）没有任何社区属性 —— 邻居的平台不该跟支付宝抢这单生意；
 *   · 卡券不是品类而是**销售形式** —— 理发次卡本质是「理发服务」的预售，
 *     它属于那家店的店铺页和服务品类，不属于一个独立频道。
 *     人的决策链是「我要理发」→「办卡划算」，没有人会去逛「卡券」。
 * 两者的 CATEGORY_TYPE / 履约策略 / 商品数据全部保留，商家照常可以上架，
 * 只是走店铺页与搜索触达。二期若真有量，再决定给不给独立入口。
 */

/** 首屏到过没有。**不是 `loading`** —— 那个含下拉刷新，刷新时把列表换成空态是另一个 bug */
const loaded = ref(false);
/** 这次没取到。**与「确定为空」是两件事** —— 网络不通时不该显示「还没有…」 */
const failed = ref(false);

async function load(next = false) {
  if (next && (loading.value || list.value.length >= total.value)) return;
  const serial = ++requestSerial;
  loading.value = true;
  try {
    const requestedPage = next ? page.value + 1 : 1;
    // 与首页同一条约束：送不到我这个社区的商品不该出现在「逛」的场景里 ——
    // 让人点进去才发现没法自提，比一开始就不展示更糟。
    // （搜索页不加这个限制：那是**主动找特定商家**，用户自己清楚在找什么。）
    const res = await api.goodsList({
      type: active.value,
      page: requestedPage,
      size: 20,
      communityNo: community.community?.communityNo,
      // 坐标让商家画的地图范围也参与筛（ADR-034）；取不到就不传
      ...(location.browsePointE6 ?? {}),
    });
    if (serial !== requestSerial) return;
    list.value = next ? [...list.value, ...res.records] : res.records;
    total.value = res.total;
    page.value = requestedPage;
    failed.value = false;
  } catch {
    if (serial === requestSerial) failed.value = true;
  } finally {
    if (serial === requestSerial) {
      loading.value = false;
      loaded.value = true;
    }
  }
}

function switchTab(type: CategoryType) {
  active.value = type;
  // 别让上一个品类的货留在新页签底下
  list.value = [];
  total.value = 0;
  loaded.value = false;
  void load();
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

function gotoSearch() {
  uni.navigateTo({ url: ROUTES.search });
}

function openGoods(g: Goods) {
  uni.navigateTo({ url: goodsUrl(g) });
}

onReachBottom(() => { void load(true); });
onShow(() => {
  load();
  // 进页即弹（2026-10-08 拍板）：没手机号就把授权层摆出来
});
</script>

<template>
  <sh-scaffold title-key="tab.category" tab="category">
    <view class="sh-searchbox searchentry" @tap="gotoSearch">
      <text class="txt-sub">{{ $t("search.placeholder") }}</text>
    </view>

    <view class="sh-block">
      <view class="sh-block__head sh-block__head--tabs">
        <sh-tabs
          :items="
            tabs.map((t) => ({
              key: t.type,
              label: String($t(`category.${t.key}`)),
            }))
          "
          :active="active"
          @change="switchTab"
        ></sh-tabs>
      </view>

      <biz-goods-card
        v-for="g in list"
        :key="g.goodsNo"
        :goods="g"
        @add="add(g, $event)"
        @tap="openGoods(g)"
      ></biz-goods-card>

      <text v-if="list.length && list.length < total" class="sh-link more" @tap="load(true)">{{ $t("common.loadMore") }}</text>

      <!-- 加了社区过滤之后，「空」的含义变了：不是没上架，是**这个社区没人做这门生意**。
           照旧显示「还没有内容」会让人以为 App 坏了 -->
      <sh-empty
        bare
        v-if="!list.length" :pending="!loaded" :failed="failed" @retry="load()"
        :text="$t('category.emptyInCommunity')"
      ></sh-empty>
    </view>
  </sh-scaffold>
</template>

<style scoped>
.more {
  display: block;
  padding: 24rpx 0;
  text-align: center;
}
.searchentry {
  margin-bottom: 24rpx;
}
</style>
