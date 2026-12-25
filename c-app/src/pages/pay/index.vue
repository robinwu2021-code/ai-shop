<script setup lang="ts">
// 收银台与服务端确认结果：待付款、待收款、确认中及终态。
//
// ⚠️ **端侧不自判支付成功**。requestPayment 返回的只是「用户完成了交互」，
// 真正的成功以后端支付回调为准 —— 所以唤起支付后要回查订单状态，而不是直接跳成功页。
// 这条在 ports/payment.ts 里也写了，是所有支付接入最容易错的地方。
import { computed, onUnmounted, ref } from "vue";
import { useI18n } from "vue-i18n";
import { onLoad, onHide, onShow } from "@dcloudio/uni-app";
import { api } from "@/api";
import { requestPayment } from "@shared/ports/payment";
import { codeLabelKey, showVerifyCode } from "@shared/strategies/order-view";
import { orderSubscribeTmpls, requestSubscribe } from "@shared/ports/push";
import { CATEGORY_TYPE, ROUTES } from "@shared/utils/constants";
import { countdown } from "@ai-shop/core/datetime";
import { money } from "@shared/utils/format";
import type { Order } from "@shared/types";
import type { PayMethodItem, PayMethodList, PointsOrderState } from "@/api/contract";
import { confirm } from "@ai-shop/ui/prompt";
import { PaymentResultPoller, paymentPhase } from "@/shared/payment-result";
import { clearCheckoutKey } from "@/shared/checkout-key";

const { t } = useI18n();

const order = ref<Order | null>(null);
const pointsState = ref<PointsOrderState | null>(null);
const processing = computed(() => order.value?.status === "POINTS_PROCESSING");
const reconfirm = computed(() => processing.value && pointsState.value?.phase === "RECONFIRM");
const paying = ref(false);
/** 可用支付方式。null = 还没拉到 */
const methodList = ref<PayMethodList | null>(null);
/** 用户选中的通道。默认第一个可用的 */
const chosen = ref<string>("");
const now = ref(Date.now());
let timer: ReturnType<typeof setInterval> | undefined;


const awaitingConfirmation = ref(false);
const phase = computed(() => paymentPhase(order.value?.status, awaitingConfirmation.value));
const paid = computed(() => phase.value === "paid");
const resultHint = computed(() => ({ offline: "pay.pendingOffline", confirming: "pay.confirmPending",
  cancelled: "pay.orderCancelled", refunded: "pay.orderRefunded", unknown: "pay.unknownResult",
 } as Record<string, string>)[phase.value] || "pay.unknownResult");
const poller = new PaymentResultPoller();
let visible = true;
let loadGeneration = 0;
let checkoutCleared = false;
let invokingPayment = false;
let resumePayment: ((visible: boolean) => void) | undefined;

function resumeWhenVisible(): Promise<boolean> {
  return visible ? Promise.resolve(true) : new Promise((resolve) => { resumePayment = resolve; });
}


/** 那串码叫什么。与订单详情共用一份判据，别在两处各写一个三分支 */
const codeLabel = computed(() =>
  codeLabelKey(order.value?.items[0]?.type, order.value?.fulfillment),
);
const showCode = computed(() =>
  showVerifyCode(order.value?.items[0]?.type, order.value?.fulfillment),
);

/**
 * 能不能点「去支付」。
 *
 * <b>拉不到列表、或者商家还没进件（configured=false）时照常放行</b> ——
 * 只有「确实配过、而一种都不可用」才拦。两者都是空列表，
 * 而端上要做的事正好相反。
 */
const canPay = computed(() => {
  if (order.value?.paymentResolution) return false;
  const list = methodList.value;
  if (!list || !list.configured) return true;
  return list.methods.some((m) => m.available);
});

/** 拦住时要说明原因，别只给一个灰按钮 */
const blockedReason = computed(() => {
  if (order.value?.paymentResolution) return String(t("pay.manualRequired"));
  const list = methodList.value;
  if (!list || !list.configured || list.methods.some((m) => m.available)) return "";
  return String(t("pay.noUsableMethod"));
});
const expired = computed(
  () =>
    !!order.value?.payDeadlineAt &&
    order.value.status === "WAIT_PAY" &&
    now.value > order.value.payDeadlineAt,
);

/** 支付成功后的引导语按品类分：自提码 / 兑换码 / 卡包 / 物流 */
const doneHintKey = computed(() => {
  const o = order.value;
  if (!o) return "pay.doneGeneric";
  const type = o.items[0]?.type;
  if (type === CATEGORY_TYPE.VIRTUAL) return "pay.doneVirtual";
  if (type === CATEGORY_TYPE.CARD) return "pay.doneCard";
  if (o.verifyCode) return "pay.donePickup";
  return "pay.doneGeneric";
});

/** 这次没取到。**与「这个东西不存在」是两件事** —— 整页都挂在 `order` 后面，
 *  拉不到连外壳都不渲染，是一整块白屏：没有导航栏、没有一个字、退不回去 */
const failed = ref(false);
/** 重试要把单号带回去 —— `@retry` 不带参数 */
const currentNo = ref("");

async function load(orderNo: string) {
  resumePayment?.(false);
  resumePayment = undefined;
  invokingPayment = false;
  const generation = ++loadGeneration;
  poller.cancel();
  currentNo.value = orderNo;
  order.value = null;
  pointsState.value = null;
  awaitingConfirmation.value = false;
  checkoutCleared = false;
  methodList.value = null;
  chosen.value = "";
  paying.value = false;
  try {

    let detail = await api.orderDetail(orderNo);
    const payNo = detail.payOrderNo || detail.orderNo;
    if (payNo !== detail.orderNo) detail = await api.orderDetail(payNo);
    if (generation !== loadGeneration || !visible) return;
    currentNo.value = payNo;
    order.value = detail;
    if (detail.status === "POINTS_PROCESSING") {
      try {
        pointsState.value = await api.orderPointsState(payNo);
        if (generation !== loadGeneration || !visible) return;
      } catch {
        pointsState.value = null;
      }
    }

    failed.value = false;
    if (detail.status === "WAIT_PAY" && !detail.paymentResolution) {
      try {
        const list = await api.payMethods(payNo);
        if (generation !== loadGeneration || !visible) return;
        methodList.value = list;
        chosen.value = list.methods.find((m) => m.available)?.payChannel ?? "";
      } catch { /* 网络抖动时仍允许服务端验证通道。 */ }
    }
  } catch {

    if (generation === loadGeneration && visible) failed.value = true;

  }
}

function acceptResult(value: Order): boolean {
  order.value = value;
  if (paid.value) {
    awaitingConfirmation.value = false;
    if (!checkoutCleared) { clearCheckoutKey(); checkoutCleared = true; }
  }
  if (value.paymentResolution) awaitingConfirmation.value = false;
  return value.status !== "WAIT_PAY" || !!value.paymentResolution;
}

async function refreshResult() {
  if (!currentNo.value || !visible) return;
  try {
    await poller.run(() => api.payResult(currentNo.value), acceptResult, true);
  } catch (e) {
    if (visible) uni.showToast({ title: (e as Error).message, icon: "none" });
  }
}

async function pay() {
  const o = order.value;

  if (!o || paying.value || expired.value || !canPay.value || phase.value !== "waiting") return;
  const generation = loadGeneration;
  const active = () => visible && generation === loadGeneration;

  paying.value = true;
  try {
    /*
     * **顺序：先向后端下单拿真参数，再唤起收银台。**
     *
     * 此前是反的 —— 先 requestPayment({}) 唤起（传的是空对象），
     * 再调 payOrder。那样端上唤起的是一个没有任何通道参数的收银台，
     * 而 mock 下它「成功」了，于是这条链看起来是通的。
     * 真通道上它一定失败，且失败在用户面前。
     */
    const init = await api.payOrder(currentNo.value, chosen.value || undefined);
    if (!active()) return;
    currentNo.value = init.orderNo || currentNo.value;

    /*
     * **应付 0 元：后端已经结清了，不要唤起收银台。**
     *
     * 优惠/券/积分任何一种都能把应付打到 0，而 0 元不需要向任何外部系统付款。
     * 拿一组空参数去 requestPayment 的话，通道会回一个参数错 ——
     * 用户看到的是「下单成功却付不了」，而这单其实已经付掉了。
     *
     * 判 `settled` 不判 `payChannel === "FREE"`：通道名是后端的实现细节，
     * 将来多一个免支付的来源就要改这里。见 TDD-零元订单支付 §4.2。
     */
    if (init.settled) {
      awaitingConfirmation.value = true;
      await refreshResult();
      if (active() && paid.value) uni.showToast({ title: String(t("pay.freeSettled")), icon: "none" });
      return;
    }

    // 参数原样透传：不同通道字段完全不同，端上不该翻译成一套「统一格式」
    awaitingConfirmation.value = true;
    invokingPayment = true;
    const res = await requestPayment(init.payParams);
    if (generation !== loadGeneration) return;
    invokingPayment = false;
    if (!await resumeWhenVisible() || !active()) return;
    if (res.cancelled) {
      awaitingConfirmation.value = false;
      uni.showToast({ title: String(t("pay.cancelled")), icon: "none" });
      // 取消不是失败：单还在，用户可以换一种方式再来（后端会换新的商户单号）
      return;
    }
    if (!res.invoked) {
      awaitingConfirmation.value = false;
      /*
       * **唤起失败要把通道的原话说出来。**
       *
       * 此前这里什么都不做，直接往下走 —— 于是「微信根本没弹出来」与
       * 「弹出来了但没付」在界面上长得一模一样，都是回到订单页。
       * 而微信在这一步说的是很具体的话（未开通支付、appid 不匹配、签名错），
       * 那句话是排查这条链唯一的输入。
       */
      // 走库里的 sh-confirm 而不是 uni.showModal：系统弹框在四个端上长相各不相同
      // （小程序是微信的样式、H5 是浏览器的），而这一句是排查支付链路唯一的输入，
      // 不该由平台决定它长什么样。`alert` = 只有一个「知道了」，对应 showCancel: false。
      // ⚠️ 说明文字的字段名是 `hint` 不是 `content` —— ConfirmOptions 没有 content，
      // 写错不报错，那句通道原话会被静默丢掉（CLAUDE.md 记过同一个坑）。
      void confirm({
        title: String(t("pay.invokeFailedTitle")),
        hint: res.failReason || String(t("pay.invokeFailedUnknown")),
        alert: true,
      });
      return;
    }
    /*
     * 订阅消息必须由用户点击行为（或支付回调）当下调起，支付回来这一刻是收集授权的最佳时机。
     * **要排在回查订单那次 await 前面**：原来排在它后面，隔了一次网络请求，
     * 已经不算「支付回调当下」了，授权框弹不出来（TDD-物流模块 批 4 T4.1）。
     * 收集与上报是两步：不上报的话后端额度永远是 0，一条都发不出。
     *
     * 问哪几个按履约方式定（TDD-微信订阅消息优先 §2.2）：自提 → 到货、商家配送 → 开始配送、拼团 → 团结果；
     * **快递不问、退款不问** —— 微信支付单的发货与退款到账微信支付自己推（AC6）。
     * 用的是付款前那份订单（`o`）：回查在后面，等它就晚了。
     */
    const tmpls = orderSubscribeTmpls(o.fulfillment, { offline: false, grouped: !!groupNoOf(o) });
    const subscribed = requestSubscribe(tmpls).then((r) => {
      if (r.accepted.length) void api.subscribeReport(r.accepted, true);
      if (r.rejected.length) void api.subscribeReport(r.rejected, false);
    });
    // 以回查为准，不用端侧返回值判成功
    awaitingConfirmation.value = true;
    await poller.run(() => api.payResult(currentNo.value), acceptResult);
    if (!active()) return;

    /*
     * **团单付完直接落在自己的团页**（原型 p04）：倒计时、人头、一颗「邀请邻居来拼」。
     * 落在订单页的话，开团的人不知道下一步该干什么 —— 而团成不成正取决于他转不转发。
     * 先等订阅授权框走完再跳：那个框必须挂在这一次点击上，页面一换它就弹不出来。
     */
    const groupNo = paid.value ? groupNoOf(order.value) : "";
    if (groupNo) {
      await subscribed.catch(() => {});
      if (active()) uni.redirectTo({ url: `${ROUTES.group}?groupNo=${groupNo}&paid=1` });
    }
  } catch (e) {
    if (active()) uni.showToast({ title: (e as Error).message, icon: "none" });
  } finally {
    if (generation === loadGeneration) { paying.value = false; invokingPayment = false; }
  }
}

async function cancel() {
  const o = order.value;
  if (!o) return;
  const ok = await confirm({ title: String(t("pay.cancelTitle")), hint: String(t("pay.cancelTip")) });
  if (!ok) return;
  /*
   * **失败要说话，而且要留在原地。**
   *
   * 此前这里是裸的 `await api.cancelOrder(...)` 接一句跳转：取消被后端拒时
   * （单已经支付成功、状态机不允许迁移、网络断了），既不跳转也不提示 ——
   * 用户点了「取消订单」、确认了一次，然后什么都没发生。
   * 同一个动作在订单详情页是接住并 toast 的，两处写法不一致。
   */
  try {
    await api.cancelOrder(o.orderNo);
  } catch (e) {
    uni.showToast({ title: (e as Error).message, icon: "none" });
    return;
  }
  uni.redirectTo({ url: `${ROUTES.orders}` });
}

async function cancelForReconfirm() {
  const o=order.value;
  if (!o || !reconfirm.value) return;
  const ok=await confirm({ title: String(t("pay.pointsReconfirmTitle")),
    hint: String(t("pay.pointsReconfirmHint")) });
  if (!ok) return;
  try {
    await api.cancelOrder(o.orderNo);
    clearCheckoutKey();
    uni.switchTab({ url: ROUTES.cart });
  } catch (e) {
    uni.showToast({ title: (e as Error).message, icon: "none" });
  }
}

/** 这笔支付里参团的那一单的团号。支付视角下团号挂在子单上 */
function groupNoOf(o: typeof order.value): string {
  if (!o) return "";
  return o.groupNo || o.subOrders?.find((x) => x.groupNo)?.groupNo || "";
}

function gotoOrder() {
  uni.redirectTo({ url: `${ROUTES.order}?orderNo=${order.value?.subOrders?.[0]?.orderNo || order.value?.orderNo}` });
}

function gotoHome() {
  uni.switchTab({ url: ROUTES.home });
}

onLoad((q) => {
  visible = true;
  const no = (q?.orderNo as string) || "";
  /*
   * **`auto=1`：下单页刚提交完，直接把微信支付拉起来**（执行计划 B3，原型 k02）。
   *
   * 此前首次下单要点两次：提交 → 落到这一页 → 再点「立即支付」。第二次点击
   * 不提供任何信息，纯粹是一道多出来的手续。
   *
   * <p><b>为什么是「这一页自动触发」而不是「下单页自己拉起」</b>：
   * 支付这一步有一堆分支 —— 0 元已结清、用户取消、唤起失败要把通道原话说出来、
   * 付完要收订阅授权、团单要落团页、幂等键要作废。把它们复制到下单页去，
   * 两处迟早分岔，而分岔的是钱的路。所以逻辑只留一份，下单页只是带个参数过来。
   *
   * 用户看到的是：点一次「立即支付」，微信面板直接弹出来；
   * 取消或失败时退回的正是这一页（单已经建好、倒计时在走）。
   */
  if (no) {
    const loading = load(no);
    const generation = loadGeneration;
    void loading.then(() => {
      if (visible && generation === loadGeneration && q?.auto === "1" && order.value?.status === "WAIT_PAY") {
        void pay();
      }
    });
  }
  timer = setInterval(() => (now.value = Date.now()), 1000);
});

onHide(() => { visible = false; poller.cancel(); });
onShow(() => {
  visible = true;
  if (resumePayment) { const resume = resumePayment; resumePayment = undefined; resume(true); return; }
  if (invokingPayment) return;
  if (!order.value && currentNo.value) void load(currentNo.value);
  else if (awaitingConfirmation.value) void refreshResult();
});
onUnmounted(() => { visible = false; resumePayment?.(false); resumePayment = undefined; loadGeneration++; poller.cancel(); clearInterval(timer); });
</script>

<template>
  <sh-scaffold title-key="pay.title"
    :pending="!order"
    :failed="failed"
    @retry="() => load(currentNo)"
  >
    <!-- 正文全靠 `order` 解引用，所以要一层 `v-if` 让 vue-tsc 收窄类型。
         **不写在 `<sh-scaffold>` 上**：写在那儿的话，`order` 为空时连外壳都不渲染 ——
         没有导航栏、没有一个字，退不回去。守卫留在这里，外壳照常在。 -->
    <template v-if="order">
      <template v-if="processing">
        <view class="sh-card points-processing">
          <text class="txt-display">
            {{ $t(reconfirm ? "pay.pointsReconfirmTitle" : "pay.pointsProcessing") }}
          </text>
          <text class="txt-caption points-processing__hint">
            {{ $t(reconfirm ? "pay.pointsReconfirmHint" : "pay.pointsProcessingHint") }}
          </text>
        </view>
        <sh-actionbar class="bar-center" :pad="220">
          <view v-if="reconfirm" class="sh-btn" @tap="cancelForReconfirm">
            {{ $t("pay.pointsReconfirmAction") }}
          </view>
          <template v-else>
            <view class="sh-btn" @tap="load(currentNo)">{{ $t("pay.refreshResult") }}</view>
            <text class="sh-link sh-hit" @tap="gotoOrder">{{ $t("pay.viewOrder") }}</text>
          </template>
        </sh-actionbar>
      </template>
      <template v-else>
        <text v-if="order.paymentResolution && phase !== 'waiting'" class="txt-caption block-reason">{{ $t("pay.manualRequired") }}</text>
        <!-- 待支付 -->

        <template v-if="phase === 'waiting'">

          <view class="sh-card hero">
            <text class="txt-hero hero__amount sh-num">{{ money(order.amount.payableMinor) }}</text>
            <text class="txt-caption hero__label">{{ $t("pay.payable") }}</text>
            <!--
              这次付款覆盖哪几笔单。**只有跨商家时才出现** —— 单商家时它等于把
              总额又抄了一遍，是噪音。
              放在金额下面而不是折叠起来：用户在这一屏要回答的是「我付的是什么」，
              而拆单是这个问题里最容易意外的那部分。
            -->
            <view v-if="(order.subOrders?.length ?? 0) > 1" class="subs">
              <text class="txt-caption subs__title">{{ $t("pay.covers", { n: order.subOrders!.length }) }}</text>
              <view v-for="s in order.subOrders" :key="s.orderNo" class="subs__row sh-row sh-row--between">
                <text class="txt-sub subs__name txt-ink">{{ s.store?.storeName || s.merchantName }}</text>
                <text class="txt-sub sh-num">{{ money(s.amount.payableMinor) }}</text>
              </view>
            </view>

            <view v-if="order.payDeadlineAt" class="cd" :class="{ 'is-expired': expired }">
              <text class="txt-bold cd__text sh-num is-warning">
                {{ expired
                  ? $t("pay.expired")
                  : $t("pay.remain", { t: countdown(order.payDeadlineAt - now) }) }}
              </text>
            </view>
          </view>

          <view class="sh-card block">
            <!--
              支付方式来自后端算好的交集，不再写死「微信支付」。
              不可用的也列出来并显示原因 —— 过滤掉的话用户会问
              「为什么别人有支付宝我没有」，而客服答不上来。
            -->
            <view
              v-for="m in methodList?.methods ?? []"
              :key="m.payChannel"
              class="method sh-row"
              :class="{ 'is-on': m.payChannel === chosen, 'is-off': !m.available }"
              @tap="m.available && (chosen = m.payChannel)"
            >
              <text class="method__icon">{{ m.payChannel === "ALIPAY" ? "💙" : "💚" }}</text>
              <view class="method__body">
                <text class="txt-strong method__name">{{ m.name || m.payChannel }}</text>
                <text v-if="!m.available && m.unavailableReason" class="txt-caption txt-quiet">
                  {{ m.unavailableReason }}
                </text>
              </view>
              <text v-if="m.payChannel === chosen" class="txt-body method__tick txt-primary">✓</text>
            </view>

            <!-- 列表为空时的两种情况，文案不同：未进件是「照常可付」，无可用是「付不了」 -->
            <view v-if="!(methodList?.methods ?? []).length" class="method sh-row">
              <text class="txt-body method__name">{{ $t("pay.methodFallback") }}</text>
            </view>
          </view>

          <text v-if="blockedReason" class="txt-caption block-reason">{{ blockedReason }}</text>

          <sh-actionbar class="bar-center" :pad="220">
            <view class="sh-btn" :class="{ 'is-disabled': paying || expired || !canPay }" @tap="pay">
              {{ paying ? $t("pay.paying") : $t("pay.payNow") }}
            </view>
            <text class="sh-link sh-link--quiet cancel sh-hit" @tap="cancel">{{ $t("pay.cancel") }}</text>
          </sh-actionbar>
        </template>

        <!-- 支付完成 -->
        <template v-else-if="paid">
          <view class="sh-card done">
            <text class="done__icon">✓</text>
            <text class="txt-display done__title">{{ $t("pay.done") }}</text>
            <text class="txt-caption done__hint">{{ $t(doneHintKey) }}</text>

            <!-- 各类码共用一个字段，**标签按品类与履约方式变**（见 order 页同处说明） -->
            <!--
              兑换码换一档色：它与「到店核销码」的用法不同（一个自己去兑，一个给店员看），
              底色是唯一的区分。**这一档此前写了没接** —— `.code--redeem` 与
              `.code--redeem .code__label` 两条规则都在，模板里一次都没挂过，
              于是虚拟商品的兑换码一直和核销码长得一样。2026-09-06 接上。
            -->
            <view
              v-if="order.verifyCode && showCode"
              class="sh-notice code"
              :class="{ 'sh-notice--warning': codeLabel === 'pay.redeemCode' }"
            >
              <text class="txt-caption code__label">{{ $t(codeLabel) }}</text>
              <text class="txt-hero code__v sh-num">{{ order.verifyCode }}</text>
            </view>
          </view>

          <sh-actionbar class="bar-center" :pad="220">
            <view class="sh-btn" @tap="gotoOrder">{{ $t("pay.viewOrder") }}</view>
            <text class="sh-link sh-link--quiet cancel sh-hit" @tap="gotoHome">{{ $t("pay.keepShopping") }}</text>
          </sh-actionbar>
        </template>
        <template v-else>
          <view class="sh-card done">
            <text class="txt-display done__title">{{ $t(resultHint) }}</text>
          </view>
          <sh-actionbar class="bar-center" :pad="220">
            <view class="sh-btn" @tap="refreshResult">{{ $t("pay.refreshResult") }}</view>
            <text class="sh-link sh-hit" @tap="gotoOrder">{{ $t("pay.viewOrder") }}</text>
          </sh-actionbar>
        </template>
      </template>
    </template>
  </sh-scaffold>
</template>

<style scoped>
/* 条里除了按钮还有一行说明/取消，居中对齐 —— 定位归 `sh-actionbar`，
   这一条是这一页自己的排布。收编时它一度被连着定位一起删掉了。 */
.bar-center {
  text-align: center;
}

.hero {
  text-align: center;
  padding-top: 56rpx;
  padding-bottom: 48rpx;
}
.hero__amount {
  display: block;
}
.hero__label {
  display: block;
  margin-top: 12rpx;
}
.subs {
  margin-top: 32rpx;
  padding-top: 24rpx;
  border-top: var(--sh-hairline);
}
.subs__title {
  display: block;
  margin-bottom: 12rpx;
}
.subs__row {
  padding: 8rpx 0;
}

.cd {
  display: inline-block;
  margin-top: 28rpx;
  background: var(--sh-warning-tint);
  border-radius: 9999px;
  padding: 12rpx 28rpx;
}
.cd.is-expired {
  background: var(--sh-danger-tint);
}
.cd.is-expired .cd__text {
  color: var(--sh-danger);
}
.method {
  gap: 20rpx;
  padding: 24rpx;
  border-radius: 24rpx;
  background: var(--sh-faint);
}
.method.is-on {
  background: var(--sh-primary-tint);
}
.method__icon {
  font-size: 40rpx;
}
/*
 * 名称与「为什么不可用」竖排。
 *
 * 挤在一行的话读起来是「支付宝本单中有店铺尚未开通这种收款方式」——
 * 一句话，而它其实是两条信息。截图里一眼就看出来了。
 */
.method__body {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 4rpx;
}
.method__name {
  flex: 1;
}
/* 不可用的整块压暗，让「能点的是哪个」不用读文字就看得出来 */
.method.is-off {
  opacity: 0.55;
}
.block-reason {
  display: block;
  padding: 0 32rpx;
  color: var(--sh-warning);
}
.done {
  text-align: center;
  padding-top: 56rpx;
  padding-bottom: 48rpx;
}
.done__icon {
  display: block;
  width: 104rpx;
  height: 104rpx;
  line-height: 104rpx;
  margin: 0 auto;
  border-radius: 9999px;
  background: var(--sh-primary);
  color: var(--sh-on-primary);
  font-size: 52rpx;
  font-weight: 700;
}
.done__title {
  display: block;
  margin-top: 28rpx;
}
.done__hint {
  display: block;
  margin-top: 16rpx;
}
.code {
  margin-top: 36rpx;
}
.code__label {
  display: block;
  color: var(--sh-primary-text);
}
.sh-notice--warning .code__label {
  color: var(--sh-warning);
}
.code__v {
  display: block;
  letter-spacing: 6rpx;
  margin-top: 12rpx;
}
.cancel {
  display: block;
  margin-top: 24rpx;
}
</style>
