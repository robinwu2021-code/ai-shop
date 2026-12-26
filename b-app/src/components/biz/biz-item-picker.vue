<script setup lang="ts">
/**
 * 挑货 —— 开单时选货那一步，进货 / 报损 / 调拨三处共用。
 *
 * **抽出来是因为判据不一致，不是因为代码重复。** 抽之前三处各写一个裸列表：
 * 没有搜索、没有已选计数，几百个 SKU 时得滚十几屏去找一件 —— 而盘点页本轮
 * 刚加了搜索，于是同一个动作在四个地方是四种操作。重复的行数很少（七八行），
 * 真正的问题是**同一件事长得不一样**。
 *
 * **给了 `search` 就由后端搜。** 候选一次最多 100 件（进销存接口封顶、没有下一页），
 * 只在端上搜的话第 101 件怎么搜都没有，而界面说的是「没有匹配的商品」。
 * 停手 300ms 才发；结果回来前先列手里匹配的，不闪空。
 * 没给 `search` 的（按库位取余额，接口不认关键字）只在端上搜，靠 `limited` 把话说清楚。
 *
 * 盘点页不用这个件：它是整页勾选（先选一批再开单），形态不同 ——
 * 硬塞进弹层反而把「一次盘一批」压回「一次挑一件」。
 */
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { api } from "@/api";
import { scanCode } from "@shared/ports/scan";
import { STOCK_LIST_MAX, type StockPick } from "@/shared/stock-pick";
import type { StockBalance } from "@shared/types";

const props = withDefaults(
  defineProps<{
    visible: boolean;
    title: string;
    items: StockBalance[];
    /** 已选的 itemId。已选的置灰并标出来 —— 不标的话商家会重复点同一件 */
    picked?: string[];
    /** 右侧那个数的说明，如「账面 {n}」「可用 {n}」。各屏关心的数不一样 */
    qtyLabel?: (b: StockBalance) => string;
    /**
     * 货没取到。**件自己看不出这件事** —— `items` 是从外面传进来的，
     * 空数组既可能是「一件货都没有」也可能是「这次没请求到」，
     * 而这两句话在界面上一模一样、该给的东西正相反（建货 vs 重试）。
     */
    failed?: boolean;
    /** `items` 没列全 */
    limited?: boolean;
    /** 按关键词去后端搜 */
    search?: (q: string) => Promise<StockPick>;
    /**
     * 打开的同时直接开相机（2026-09-18）。
     *
     * <p>页面上那枚扫码钮走的就是这条：**扫码本来埋在第二层**
     * （添加商品 → 弹层 → 扫码），相机打开前要点两下。
     *
     * <p>为什么不让页面自己调 scanCode：那样进货/报损/调拨三处各写一遍扫码流程，
     * 而「没绑过的码怎么办」这条分支迟早在三处各自漂。页面只负责「开着就扫」，
     * 逻辑仍然只有这一份。
     *
     * <p>扫不中时弹层已经开着、`pendingCode` 也已就位 —— 他正好从列表里选一件绑上。
     * 这不是退路，是<b>第一次扫的必经之路</b>：条码库就是这么攒起来的
     * （运营端此刻的覆盖率是 0%）。
     */
    autoScan?: boolean;
  }>(),
  { picked: () => [], qtyLabel: undefined, failed: false, limited: false, search: undefined },
);

const emit = defineEmits<{
  pick: [b: StockBalance];
  close: [];
  retry: [];
  /** 扫到的码在列表里找不到对应的货 —— 带着码去建品。页面负责跳转 */
  create: [barcode: string];
}>();

const { t } = useI18n();
const keyword = ref("");

// 关掉时清空关键词：留着的话下次打开是上一次的筛选结果，
// 而商家以为看到的是全部 —— 一个静默的空列表
watch(() => props.visible, (v) => {
  if (!v) {
    keyword.value = "";
    // 待绑的码也要清：留着的话下次打开弹层，随手挑一件就会把它绑上去
    pendingCode.value = "";
  }
});

/** 后端搜到的。null = 没在搜，或这次还没回来 */
const found = ref<StockPick | null>(null);
const searching = ref(false);
const searchFailed = ref(false);
let searchSerial = 0;
let timer: ReturnType<typeof setTimeout> | undefined;

async function runSearch() {
  const q = keyword.value.trim();
  if (!q || !props.search) return;
  const serial = ++searchSerial;
  searching.value = true;
  searchFailed.value = false;
  try {
    const res = await props.search(q);
    if (serial === searchSerial) found.value = res;
  } catch {
    if (serial === searchSerial) searchFailed.value = true;
  } finally {
    if (serial === searchSerial) searching.value = false;
  }
}

watch(keyword, (k) => {
  clearTimeout(timer);
  searchSerial++;
  found.value = null;
  searchFailed.value = false;
  searching.value = !!k.trim() && !!props.search;
  if (searching.value) timer = setTimeout(() => void runSearch(), 300);
});

const more = computed(() => (found.value ? found.value.limited : props.limited));

function retry() {
  if (keyword.value.trim() && props.search) void runSearch();
  else emit("retry");
}

const shown = computed(() => {
  const k = keyword.value.trim().toLowerCase();
  if (!k) return props.items;
  if (found.value) return found.value.rows;
  return props.items.filter(
    (b) => b.name.toLowerCase().includes(k) || (b.specText ?? "").toLowerCase().includes(k),
  );
});

function isPicked(b: StockBalance): boolean {
  return props.picked.includes(b.itemId);
}

/**
 * 扫码找货。**加在这个件上就同时覆盖进货 / 报损 / 调拨三处** ——
 * 各页各写一遍的话，三处的失败提示迟早各自漂。
 *
 * 三段：
 * ① 命中 → 直接当成挑了这一件，不用再翻列表；
 * ② 没绑过 → **不报错**，把码留着，让商家从列表里选一件绑上（`pendingCode`）；
 * ③ 扫码取消 / 不可用 → 静默返回，商家继续用搜索。
 *
 * **第一天必然全是②**：线上 `prd_sku.barcode` 是 0/396。这不是缺陷，是设计 ——
 * 已拍板不做批量补录，数据靠用出来。所以②那条路要好走，不能是一句错误提示。
 */
const scanning = ref(false);
/** 扫到了但没绑过的那个码。有值时列表处于「选一件货绑给它」的状态 */
const pendingCode = ref("");

watch(() => props.visible, (v) => {
  /*
   * 关掉时清掉待绑的码：下次打开是一次新的开始。
   * 留着的话他会看到一句「扫到 690…，选一件绑给它」，而这一次他根本没扫 ——
   * 那条提示会把整屏的意思说错。
   */
  if (!v) {
    pendingCode.value = "";
    return;
  }
  if (props.autoScan) void scan();
});

async function scan() {
  if (scanning.value) return;
  scanning.value = true;
  try {
    const code = (await scanCode()).trim();
    if (!code) return;
    const hit = await api.mItemByBarcode(code);
    if (hit) {
      pendingCode.value = "";
      emit("pick", hit);
      return;
    }
    // 没绑过：留着这个码，等他从列表里选一件
    pendingCode.value = code;
    uni.showToast({ title: String(t("stockPick.scanUnknown")), icon: "none" });
  } catch {
    // 取消扫码、或这个端不支持 —— 都不是错误，静默回到搜索
  } finally {
    scanning.value = false;
  }
}

/** 选中一行。**有待绑的码时先绑再挑** —— 绑完下次扫同一件直接命中 */
async function choose(b: StockBalance) {
  const code = pendingCode.value;
  if (!code) {
    emit("pick", b);
    return;
  }
  pendingCode.value = "";
  /*
   * **没有 skuNo 就别绑，也别拿 itemId 冒充。**
   *
   * 条码的真源是商品域的 `prd_sku.barcode`，那边不认识进销存的 itemId。
   * 2026-09-02 这里原本写着 `props.skuNoOf ? props.skuNoOf(b) : b.itemId`，
   * 而三个调用页一个都没传那个 prop（BalanceVO 当时也没有 skuNo，传不出来）——
   * 于是每次绑码都拿 itemId 去当 skuNo，后端 NOT_FOUND，catch 吞成一个
   * 一闪而过的 toast，货照样选中。**绑码 100% 失败，而界面上看不出来**：
   * 真机上连扫两次同一个码，第二次仍然提示「还没绑过」。
   *
   * 两个域的 ID 长得都像编号，冒充了不会有人报错 —— 所以这里宁可不绑。
   */
  if (!b.skuNo) {
    // 没有映射的物料（独立交付形态下的自有主数据）绑不了码。**说出来**，
    // 静默跳过的话，商家会以为绑上了，下次扫不中时无从判断是哪一步没成
    uni.showToast({ title: String(t("stockPick.scanNoSku")), icon: "none" });
    emit("pick", b);
    return;
  }
  try {
    await api.mBindBarcode({ skuNo: b.skuNo, barcode: code });
    uni.showToast({ title: String(t("stockPick.scanBound")), icon: "none" });
  } catch (e) {
    // **绑失败不挡挑货**：他这一单还是要记的，码下次再绑
    uni.showToast({ title: (e as Error).message, icon: "none" });
  }
  emit("pick", b);
}
</script>

<template>
  <sh-sheet :visible="visible" :title="title" @close="emit('close')">
    <!--
      搜索常驻，不做成「货多了才出现」：出现与否取决于数据，人就学不会它在哪。

      类是 `field__input`（base.css 里定义的那一个）。**没有 `sh-input` 这个类** ——
      写它不会报错，只是没有边框：那一行看上去是一句灰色提示语，
      商家根本不知道能点进去打字。
    -->
    <input
      v-model="keyword"
      class="field__input pick__search"
      :placeholder="String($t('stockPick.searchPh'))"
      :maxlength="32"
      confirm-type="search"
    />

    <!--
      扫码按钮贴着搜索框：它们是同一件事的两种做法（找到那件货），
      分开摆的话商家会以为扫码是另一个功能。
    -->
    <text class="sh-link pick__scan" @tap="scan">{{ $t("stockPick.scan") }}</text>

    <!-- 扫到了没绑过：这一屏此刻的意思变了，得说出来，否则他不知道点一行会发生什么 -->
    <view v-if="pendingCode" class="pick__pending">
      <text class="sh-hint">{{ $t("stockPick.scanBindHint", { code: pendingCode }) }}</text>
      <!--
        ★ **这个码对应的货根本不在列表里时的出路**（2026-09-18 店主：
        「扫描条码，如果不存在，可以新增」）。

        上面那句让他「从下面选一件绑上」—— 前提是那件货已经建过。
        第一次进一种新货时它不在列表里，而改之前这里是条死路：
        只能退出去建品、回来重扫，而进货单的草稿还开着。

        跳建品页并把码带过去，**不在这儿就地建一个最简商品** ——
        建品有类目授权、资质、审核那一串闸门，在弹层里复刻一个简化表单
        等于开第二条建品路径，而那条路会绕开它们。
      -->
      <text class="sh-link pick__new" @tap="emit('create', pendingCode)">
        {{ $t("stockPick.scanCreate") }}
      </text>
    </view>

    <text v-if="picked.length" class="sh-hint pick__count">
      {{ $t("stockPick.picked", { n: picked.length }) }}
    </text>

    <sh-empty
      v-if="!shown.length"
      compact
      :pending="searching"
      :failed="failed || searchFailed"
      @retry="retry"
      :text="String($t('stockPick.empty'))"
    ></sh-empty>

    <view
      v-for="b in shown"
      :key="b.itemId"
      class="pick sh-row sh-row--between sh-row--baseline"
      :class="{ 'pick--on': isPicked(b) }"
      @tap="choose(b)"
    >
      <!--
        「已下架」跟在名字后面，不另起一行 —— 它是**这一行是哪件货**的一部分，
        不是附加信息。线上有 13 组同名同规格的物料，弹层里几行完全一样
        （同库位、库存也一样），不标出来商家挑哪一行都不知道自己挑的是什么。
      -->
      <text class="txt-body">
        {{ b.name }}{{ b.specText ? ` · ${b.specText}` : "" }}
        <text v-if="b.flags.includes('OFF_SALE')" class="sh-muted">{{ $t("stock.offSale") }}</text>
      </text>
      <text class="sh-muted sh-num">
        {{ qtyLabel ? qtyLabel(b) : b.onHand }}
      </text>
    </view>

    <text v-if="more" class="sh-hint pick__more">
      {{ search ? $t("stockPick.limitedSearch", { n: STOCK_LIST_MAX }) : $t("stockPick.limitedScan", { n: STOCK_LIST_MAX }) }}
    </text>
  </sh-sheet>
</template>

<style scoped>
.pick__search {
  margin-bottom: 12rpx;
}
.pick__more {
  display: block;
  padding: 16rpx 0;
}
.pick__count {
  display: block;
  padding-bottom: 8rpx;
}
/* 扫码贴着搜索框右下：它是搜索的另一种做法，不是另一个功能 */
.pick__scan {
  display: block;
  text-align: end;
  padding-bottom: 8rpx;
}
.pick__pending {
  display: block;
  padding-bottom: 8rpx;
}
/* 「新建」跟在那句提示后面：它是这句话的出路，不是另一个功能 */
.pick__new {
  display: block;
  margin-top: 8rpx;
}
.pick {
  padding: 20rpx 0;
}
.pick + .pick {
  border-top: var(--sh-hairline-soft);
}
/* 已选的压暗但**仍可点** —— 再点一次是加一行（同一件货分两笔进货是常事），
   禁掉的话商家以为坏了 */
.pick--on {
  opacity: 0.45;
}
</style>
