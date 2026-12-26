<script setup lang="ts">
// 结算页。
//
// 五条履约线在这一页收敛，但**收货信息区**各不相同：
//   PICKUP       → 自提点（用已绑定的，可临时改点）
//   DELIVERY     → 地址簿选地址（社区内配送）
//   EXPRESS      → 地址簿选地址（跨区快递）
//   STORE_VERIFY → 无收货，展示核销门店
//   APPOINTMENT  → 无收货，展示已选预约时段
//   INSTANT      → 无收货，发码到订单
// 差异只在这一块，金额与提交是共用的 —— 与 strategies 的分层保持一致。
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { onHide, onLoad, onShow } from "@dcloudio/uni-app";
import { api } from "@/api";
import { ApiError } from "@shared/net/http-client";
import { checkoutKey, checkoutKeyBoundTo } from "@/shared/checkout-key";
import { segmentByMerchant, useCartStore } from "@/stores/cart";
import { useCommunityStore } from "@/stores/community";
import { useConfigStore } from "@/stores/config";
import { useLocationStore } from "@/stores/location";
import { useUserStore } from "@/stores/user";
import BizLoginConsent from "@/components/biz/biz-login-consent.vue";
import BizPhoneLoginButton from "@/components/biz/biz-phone-login-button.vue";
import { ACTIVITY_NONE, FULFILLMENT, PAY_MODE, PICKUP_FAR_M, ROUTES, TRADE_RULES } from "@shared/utils/constants";
import { distance as fmtDistance, money } from "@shared/utils/format";
import { commonOffset, dateTimeAt } from "@ai-shop/core/datetime";
import { choicesOf, loadSchedule, type AppointmentChoice } from "@/shared/appointment-choices";
import { pricingFor } from "@shared/strategies/pricing";
import type { OrderPointsQuote } from "@/api/contract";
// 券能减多少与后端同一套算法算 —— 两处各写一遍就会出现「页面说减 8，付完只减 5」
import { couponDiscount } from "@shared/strategies/pricing/types";
import { currentCurrency } from "@shared/utils/money";
import type { ActivityChoice, Address, CartItem, CheckoutCapability, CheckoutOffers, CouponBestResult, DiscountLine, FulfillmentType, OrderItem, OrderAmount, StoreSchedule, UserCoupon } from "@shared/types";
import { confirm } from "@ai-shop/ui/prompt";
import { metersBetweenE6, withinDeliveryRange } from "@shared/utils/geo";
import { pickedAddress } from "@/shared/address-pick";
import { orderSubscribeTmpls, requestSubscribe } from "@shared/ports/push";

const { t } = useI18n();
const cart = useCartStore();
const community = useCommunityStore();
const config = useConfigStore();
const user = useUserStore();
const loginContinuation = ref(false);
const revalidating = ref(false);
let pageGeneration = 0;
let pageActive = true;
function cancelCheckoutContinuation() { pageActive = false; pageGeneration++; loginContinuation.value = false; revalidating.value = false; }
onHide(cancelCheckoutContinuation);
onBeforeUnmount(cancelCheckoutContinuation);
/** 「先留个手机号」弹层。绑完自动继续提交，不用他再点一次 */


const fulfillment = ref<FulfillmentType>(FULFILLMENT.PICKUP);
const items = ref<CartItem[]>([]);
const addresses = ref<Address[]>([]);
const addressId = ref("");
const addressOverrides = ref<Record<string, string>>({});
/** 我领到的券（`/mp/coupon/mine`）。不是领券中心那批 —— 见 onMounted */
const coupons = ref<UserCoupon[]>([]);
const couponNo = ref("");
const remark = ref("");
const usePoints = ref(false);
const pointBalance = ref(0);
const submitting = ref(false);
/** 预约时段：从商品详情带过来 */
const appointmentAt = ref<number | undefined>(undefined);
/** 门店开了排期才有 */
const appointmentSlotNo = ref<string | undefined>(undefined);

/**
 * 需要收货地址的履约方式。
 *
 * ⚠️ **上门预约也要**：师傅要知道去哪。这里此前只有快递与自送，
 * 而后端的 `SHIPPED_FULFILLMENTS` 已经把 APPOINTMENT 算进去 ——
 * 两边不一致的表现是：端上放行、后端拒收，用户点提交拿到一个说不清的错误。
 */
const needAddress = computed(
  () =>
    fulfillment.value === FULFILLMENT.DELIVERY ||
    fulfillment.value === FULFILLMENT.EXPRESS ||
    fulfillment.value === FULFILLMENT.APPOINTMENT,
);
const needPickup = computed(() => fulfillment.value === FULFILLMENT.PICKUP);
/** 要选时段的履约方式。**没有时间的预约单商家不知道该几点去** */
const needAppointment = computed(() => fulfillment.value === FULFILLMENT.APPOINTMENT);

/** 这一单各门店的时区，试算带回来；试算没成功过就是空的 */
const storeZones = ref<(string | null | undefined)[]>([]);
const storeNos = ref<string[]>([]);
/**
 * 预约按门店时区算，不看手机时区。一次结算只提交一个时刻，所以几家店的时区要相同（"MIXED" = 不同）。
 * null = 还不知道，这时不给选也不给提交，不猜。
 */
const storeOffset = computed(() => commonOffset(storeZones.value));
/** 这一单各门店的排期，与 `storeNos` 一一对应。null = 还没取到 */
const schedules = ref<StoreSchedule[] | null>(null);
const scheduleFailed = ref(false);
const choices = ref<AppointmentChoice[]>([]);
/** 原来选的时段约不上了，等他重选 */
const slotLost = ref(false);
/** 约不了时间的原因；空串 = 能约 */
const appointmentBlocked = computed(() => {
  if (storeOffset.value === "MIXED") return String(t("confirm.whyStoreTimeMixed"));
  if (storeOffset.value === null) return String(t(amountPending.value ? "confirm.calculating" : "confirm.whyNoStoreTime"));
  if (scheduleFailed.value) return String(t("confirm.whyNoSchedule"));
  if (!schedules.value) return String(t("confirm.calculating"));
  // 一个时段只属于一家店，几家店没法共用一个时段号
  if (schedules.value.length > 1 && schedules.value.some((s) => s.scheduled)) return String(t("confirm.whySlotSeparate"));
  if (!choices.value.length) return String(t("confirm.whyNoOpenSlot", { n: TRADE_RULES.appointmentWindowDays }));
  return "";
});
const appointmentText = computed(() => (appointmentAt.value && typeof storeOffset.value === "number"
  ? dateTimeAt(appointmentAt.value, storeOffset.value) : ""));

let scheduleSeq = 0;
/** 取各门店的排期，并核对已选的时段还在不在 */
async function refreshSchedule() {
  const offset = storeOffset.value;
  const seq = ++scheduleSeq;
  if (!needAppointment.value || typeof offset !== "number") return;
  scheduleFailed.value = false;
  try {
    const got = await Promise.all(storeNos.value.map((no) => loadSchedule(no, offset)));
    if (seq !== scheduleSeq) return;
    schedules.value = got;
    choices.value = choicesOf(got[0]!, offset, Date.now());
  } catch {
    if (seq === scheduleSeq) scheduleFailed.value = true;
    return;
  }
  if (appointmentAt.value && !slotStillOpen()) loseSlot();
}

/** 门店没开排期时，从别处带来的时刻不一定是整点，没过就算数 */
function slotStillOpen(): boolean {
  if (!schedules.value?.[0]?.scheduled) return !appointmentSlotNo.value && appointmentAt.value! > Date.now();
  return choices.value.some((c) => c.slotNo === appointmentSlotNo.value && c.at > Date.now());
}

/** 只清掉时段，地址、券、备注都留着 */
function loseSlot() {
  appointmentAt.value = undefined;
  appointmentSlotNo.value = undefined;
  slotLost.value = true;
}

const slotPanel = ref(false);
function openSlotPanel() {
  if (storeOffset.value === null) {
    if (!amountPending.value) void refreshAmount();
    return;
  }
  // 点开时重取：页面放久了，名额和已过的时段都会变
  void refreshSchedule();
  slotPanel.value = !appointmentBlocked.value;
}
function pickSlot(c: AppointmentChoice) {
  appointmentAt.value = c.at;
  appointmentSlotNo.value = c.slotNo;
  slotLost.value = false;
  slotPanel.value = false;
}

const location = useLocationStore();

/**
 * 把「当前位置」存成收货地址 —— **下单时才问，且问了才存**。
 *
 * <p>不自动存：地址簿上限 20 条，每次「用一下现在这儿」都存一条会很快塞满；
 * 而且送到这儿要姓名电话门牌，那些他还没填。带着坐标跳去新建地址页，
 * 让他自己补完 —— 存下来的那条才是一条**能送到的**地址。
 */
function saveHereAsAddress() {
  // 唯一的一份在 store 里 —— 这一页与收货地址页此前各写一份、走两条路
  location.gotoSaveHere({ address: ROUTES.address });
}

const address = computed(() => addresses.value.find((a) => a.addressId === addressId.value));

/** 这一单的履约方式认不认聚落。快递不认 —— 它能送到任何地方 */
const boundToCommunity = computed(
  () => fulfillment.value === FULFILLMENT.PICKUP
    || fulfillment.value === FULFILLMENT.DELIVERY,
);

/**
 * 收货地址与「这一屏的货所属聚落」对不对得上。
 *
 * <p>只在**认聚落的履约方式**下判，且两边都要有坐标 ——
 * 没坐标推不出聚落，那时拦下来只会挡住一批本来就没问题的人。
 *
 * @returns true = 可以继续（对得上，或者判不了，或者他确认了）
 */
async function confirmPlaceMismatch(): Promise<boolean> {
  if (!boundToCommunity.value) return true;
  const a = address.value;
  const c = community.community;
  if (!a || a.latE6 == null || a.lngE6 == null) return true;
  if (!c || c.latE6 == null || c.lngE6 == null) return true;
  const m = metersBetweenE6(a.latE6, a.lngE6, c.latE6, c.lngE6);
  if (m <= COMMUNITY_REACH_M) return true;
  // ⚠️ 说明文字的字段名是 `hint` 不是 `content` —— ConfirmOptions 没有 content，
  // 写成 content 的话说明文字被静默丢掉，弹框只剩一个标题（vue-tsc 会拦）
  return confirm({
    title: String(t("confirm.placeMismatchTitle")),
    hint: String(t("confirm.placeMismatchBody", { place: c.name, km: (m / 1000).toFixed(0) })),
  });
}

/**
 * 地址离这一屏的聚落多远就算「不是同一个地方」。
 *
 * <p>两公里：比围栏（1000 米量级）宽一档 —— 围栏是「算不算这个小区的人」，
 * 而这里问的是「这一单会不会送不到」，后者该松一些，
 * 否则住在小区斜对面的人每次下单都被问一遍。
 */
const COMMUNITY_REACH_M = 2000;
/**
 * 选中的券。**`couponNo` 里存的是用户持有的那一张（`userCouponNo`），不是券模板号** ——
 * 后端下单按 `userCouponNo` 查券（`CouponPortImpl.ownUserCoupon`）。
 * 2026-09-21 之前这里存的是模板号，于是真后端上选任何券都回 40002、被当成「券失效」摘掉，
 * 而 mock 按模板号查，本机一路是好的。
 */
const coupon = computed(
  () => coupons.value.find((u) => u.userCouponNo === couponNo.value)?.coupon,
);

/**
 * 可用券。**「还能不能用」以服务端的 `usableNow` 为准**（用没用过、在不在有效期，
 * 只有它知道）；端上只再判这一单自己的事：金额够不够门槛、当面付能不能用平台券。
 */
const usableCoupons = computed(() =>
  coupons.value
    .filter(
      (u) => u.usableNow && goodsMinor.value >= u.coupon.thresholdMinor
        // 当面付下平台券用不了 —— 列表里就不该出现，否则他选完才被摘掉
        && !(payMode.value === PAY_MODE.OFFLINE && u.coupon.funder === "PLATFORM"),
    )
    .map((u) => u.coupon),
);

const goodsMinor = computed(() =>
  items.value.reduce((s, it) => s + it.price * it.qty, 0),
);

const orderItems = computed(
  () =>
    items.value.map((it) => ({
      goodsNo: it.goodsNo,
      merchantNo: "",
      skuNo: it.skuNo,
      title: it.title,
      cover: it.cover,
      spec: it.spec,
      price: it.price,
      qty: it.qty,
      type: it.type,
    })) as OrderItem[],
);

/** 赠品行：不计价，只展示 */
const gifts = computed(() => items.value.filter((it) => (it.giftQty ?? 0) > 0));

/**
 * 按商家分段。**段数就是提交后会生成的子订单数**。
 *
 * 与购物车页用的是同一个函数：两页显示的段必须一致 ——
 * 各写一份的话，购物车说两家、确认页说一家，而用户只会记住后一个。
 */
const merchantSegments = computed(() => segmentByMerchant(items.value));

function addressFor(merchantNo: string): string {
  return addressOverrides.value[merchantNo] ?? addressId.value;
}
function addressObjFor(merchantNo: string): Address | undefined {
  return addresses.value.find((a) => a.addressId === addressFor(merchantNo));
}

/**
 * 每一行还能买几件（skuNo → 上限）。**来自预览** —— 只有后端算得准
 * （可售库存按门店覆盖层算），端上手里那份是商品页缓存的旧数。
 *
 * <p>没拿到就不设限：宁可让提交那一刻去拦，也不要凭旧数把人挡在这儿。
 */
const maxQtyOf = ref<Record<string, number>>({});

/** 每一行的上限是谁挡住的（skuNo → 预览那一行）。只用来说那句话，不参与夹取 */
const limitOf = ref<Record<string, OrderItem>>({});

/**
 * 到顶时说的那句话。**库存与限购是两件事**（待办设计 P1）：
 * 「仅剩 3 件」他会等补货，「每人限购 5 件，你已买 2 件」他就知道补货也没用。
 */
function maxText(skuNo: string): string {
  const row = limitOf.value[skuNo];
  const n = maxQtyOf.value[skuNo];
  if (row?.limitReason === "PER_USER" && row.limitPerUser) {
    return String(row.boughtQty
      ? t("confirm.qtyLimitBought", { limit: row.limitPerUser, bought: row.boughtQty })
      : t("confirm.qtyLimit", { limit: row.limitPerUser }));
  }
  return String(t("confirm.qtyLeft", { n }));
}

/** 这一行加到顶了没有 */
function atMax(it: CartItem): boolean {
  const m = maxQtyOf.value[it.skuNo];
  return m != null && it.qty >= m;
}

/**
 * 改数量。**只改这一单，不写回购物车** —— 下单页上的数量是这一单的意图，
 * 不是购物车状态；写回去的话，他改完没付款就退出，购物车被悄悄改了。
 *
 * <p>减到 0 = 把这一行移出本单（购物车里那行还在）。
 */
function setQty(it: CartItem, next: number) {
  const max = maxQtyOf.value[it.skuNo];
  if (next > 0 && max != null && next > max) {
    uni.showToast({ title: maxText(it.skuNo), icon: "none" });
    return;
  }
  if (next <= 0) {
    items.value = items.value.filter((x) => x.skuNo !== it.skuNo);
  } else {
    items.value = items.value.map((x) => (x.skuNo === it.skuNo ? { ...x, qty: next } : x));
  }
  // 金额、优惠、券的可用性全跟着变 —— 走与改地址同一条重算路（带 seq，过期的丢弃）
  void refreshAmount();
}

/**
 * 金额**以后端预览为准**，端上不自己算。
 *
 * ⚠️ 这里此前调的是共享定价策略 `pricingFor(type).estimate(...)`，
 * 注释写着「不在页面里另写一份公式，两边迟早对不上」——
 * 共享策略确实解决了「C 端与 B 端公式不一致」，但解决不了另一件事：
 * **端上不知道服务端有什么优惠**。活动（店铺满减）、券的可用性、积分规则
 * 全在服务端，端上只能算出一个乐观的近似值。
 *
 * 接通店铺满减那天这个差就现形了：页面显示 ¥298.80，提交后实付 ¥290.80 ——
 * 同一笔单两个金额。所以改成调 `/mp/order/preview`（后端一直有，端上从没接过）。
 *
 * 本地估算保留为**首屏兜底**：预览回来之前先给个数，否则会闪一下空白；
 * 但一旦服务端的数到了就以它为准。
 */
const serverAmount = ref<OrderAmount | null>(null);
/**
 * 这笔优惠是怎么来的（活动名 / 券名 + 各减多少）。TDD-C端优惠依据。
 * **只来自服务端** —— 本地估算那一支算不出是哪个活动减的，宁可不说。
 */
const discountLines = ref<DiscountLine[]>([]);
/** 距离文案。-1（没标坐标）与空都给空串 —— 宁可少一行，不要编一个数 */
function distanceOf(m?: number | null): string {
  return m == null || m < 0 ? "" : fmtDistance(m);
}

/** 这个点算不算远。**只影响提不提醒**，不拦提交 */
function isFar(m?: number | null): boolean {
  return m != null && m > PICKUP_FAR_M;
}

/**
 * 后端为这一单配好的自提点，**按取货点分组**。
 *
 * 买家不再挑点（TDD-C端位置选择-地址取代自提点）：地址决定他在哪，
 * 点由后端按「这家商家承接哪些 ∩ 归属链上 ∩ 离他最近」配出来。
 * 属于多个就是多个 —— 子单本来就按商家拆，各落各的。
 *
 * <b>两家配到同一个点要合并成一组</b>：按商家分会让人以为要跑两趟。
 */
const pickupGroups = ref<Array<{
  pickupNo: string;
  pickupName: string;
  merchants: string[];
  /** 离买家多远（米）。-1 = 这个点没标坐标，排不出远近；null = 这一次没算 */
  distanceM?: number | null;
}>>([]);
/** 后端没给点的那几家 —— 它们在这一带没有可用的取货点，付款前就要说 */
const pickupMissing = ref<string[]>([]);
/**
 * 试算是不是**在途**，以及上一次有没有失败。
 *
 * 金额会随地址、券、积分、支付方式一起变，每变一次就要重问一次后端。
 * 中间那段时间屏幕上挂着的是上一次的数 —— 不说一声的话，用户会以为
 * 「改完了，就是这个价」，然后在提交后看到另一个数。
 */
const amountPending = ref(false);
/** 服务端试算失败，屏幕上是本地估算。**要说出来**，两个数长得一模一样 */
const amountStale = ref(false);

/**
 * 结算页能力提示：这一车货能不能开票、能用哪些支付方式、额度够不够。
 *
 * 三件事的共同后果都是**付款那一刻才炸** —— 小微没有 H5/App 支付方式、
 * 小微不能开票、额度用尽通道直接拒收。后端一直拦得住，但买家是在
 * 点了支付之后才知道，而那时候平台既解释不清也补救不了。
 */
const capability = ref<CheckoutCapability | null>(null);
const pointsEnabled = computed(() => config.flag("points") && capability.value?.pointsEnabled === true);

/**
 * 这一单里**送不到这个地址**的商家。空数组 = 都送得到。
 *
 * <p>此前端上完全不知道这件事：用户挑地址、填完、点提交，才撞上后端的
 * `OUT_OF_DELIVERY_RANGE` —— 而那时他既不知道是哪家送不到，也不知道该换哪个地址。
 *
 * <p>口径与后端 `requireWithinDeliveryRadius` 共用一份实现（`withinDeliveryRange`），
 * **三条放行一字不差**。只在自送单上判：快递、自提都不受自送半径约束。
 */
const outOfRange = computed(() => {
  if (fulfillment.value !== FULFILLMENT.DELIVERY) return [];
  const a = address.value;
  if (!a) return [];
  return (capability.value?.merchants ?? []).filter((m) => !withinDeliveryRange(m, a));
});

/** 开不了票的商家。买完才发现开不了票，平台补救不了 —— 必须在付款前说。 */
const noInvoiceMerchants = computed(
  () => capability.value?.merchants.filter((m) => !m.invoiceCapable) ?? [],
);

/**
 * 这一车货一种支付方式都用不了。
 *
 * **拦在结算页**，别让他点下去：让他点下去只会得到一个说不清原因的「支付失败」。
 * 注意判据是「后端给了 capability 且交集为空」——
 * 拿不到 capability（接口挂了）时不拦，那是我们的问题，不该变成他不能下单。
 */
const noPayMethod = computed(
  () => !!capability.value
    // null = 未配置（进件还没走完），不是「一种都不支持」—— 混为一谈会把正常订单拦死
    && capability.value.usablePayMethods !== null
    && capability.value.usablePayMethods.length === 0,
);

/**
 * 支付方式：线上 / 当面付。
 *
 * ⚠️ **与 usablePayMethods 是两根轴**：那个是通道（微信/支付宝），
 * 这个是「线上付还是当面付」。一笔订单要同时确定两者。
 *
 * `ONLINE` 永远在后端给的集合里（四层判定的约定），所以这里不需要「没配过」那一档。
 * 拿不到 capability 时按只支持线上处理 —— 那是最保守的一档：
 * 用户照常线上付，而不是看到一个可能下不了单的选项。
 */
const payModes = computed<string[]>(
  () => capability.value?.usablePayModes ?? [PAY_MODE.ONLINE],
);
const canPayOffline = computed(() => payModes.value.includes(PAY_MODE.OFFLINE));
/**
 * 整单能不能收线上的钱 —— **看进件**：车里每家店（按门店）都配好了线上渠道，且整单交集非空。
 * 能力行里的 `payMethods` 就是这家店进件后开出来的渠道；空的就是还没进件，收不了线上的钱。
 */
const onlineReady = computed(() => {
  const cap = capability.value;
  if (!cap?.merchants?.length) return false;
  return cap.merchants.every((m) => (m.payMethods?.length ?? 0) > 0) && (cap.usablePayMethods?.length ?? 0) > 0;
});

/**
 * 这一单用哪种付法 —— **小程序里线上与线下互斥，不让买家选**（2026-09-28 用户拍板）。
 *
 * 具体付法由门店决定：线上看进件（onlineReady），线下看门店在 B 端「收款方式」里开没开（usablePayModes）。
 * 小程序只有微信一种在线付法；商家开「到付」是因为收不了线上的钱，所以：
 *   进件完成 → 只走微信；没进件但整单可线下 → 只走线下；都没有 → 按线上（维持原状）。
 * App 上多通道时改成「通道 + 当面付款同一张列表」（原型 prototypes/c-pay-method.html），那时再放开选择。
 *
 * 由 capability 推出来而不是存一个 ref：履约改成快递、线下没了，付法跟着当场回到线上，
 * 不会出现「屏幕上看不出选了线下、下单被 80011 拒」。
 */
const payMode = computed<string>(() =>
  !onlineReady.value && canPayOffline.value ? PAY_MODE.OFFLINE : PAY_MODE.ONLINE);

/**
 * 平台券在当面付下用不了。
 *
 * **不是「不想给」，是没有资金流可补**：平台券的钱最终要由平台补给商家，
 * 而当面付这笔钱从没进过平台。硬发就是白送且无处对账。
 * 商家券不受影响 —— 那是商家自己少收，与平台无关。
 */
const platformCouponBlocked = computed(
  () => payMode.value === PAY_MODE.OFFLINE && coupon.value?.funder === "PLATFORM",
);
watch(platformCouponBlocked, (blocked) => {
  /*
   * 已经选了平台券又改成当面付 → 把券摘掉，别让他带着一张用不了的券去下单。
   *
   * **而且要说一声**（执行计划 B4）：此前是静默摘掉的 —— 金额悄悄涨回去，
   * 用户以为页面算错了。券是他自己挑的，替他取消就得告诉他为什么。
   */
  if (blocked) {
    couponNo.value = "";
    uni.showToast({ title: String(t("confirm.couponDroppedOffline")), icon: "none" });
  }
});

/**
 * 积分为什么不可用。**判据来自后端**（`deductible.disabledReason`），端上不再造一套 ——
 * 四级开关、端策略、线下开关加起来有五六条，任何一条在端上重写一遍都会走岔，
 * 而走岔的表现是「结算页说能抵、下单没抵」。
 *
 * 空 = 可用。**不可用时也要显示余额**，见模板里那段注释。
 */
const pointsQuote = ref<OrderPointsQuote | null>(null);
const pointsPending = ref(false);
const pointsBlockedReason = computed(() => pointsQuote.value?.state === "AVAILABLE" ? "" : pointsQuote.value?.reason || "");

/** 额度已用尽或本单会超的商家：这家的货现在下不了单。 */
const quotaBlocked = computed(
  () => capability.value?.merchants.filter((m) => m.quotaExhausted || m.quotaWouldExceed) ?? [],
);

const localEstimate = computed(() => {
  const first = items.value[0];
  if (!first) return null;
  return pricingFor(first.type).estimate(orderItems.value, {
    fulfillment: fulfillment.value,
    currency: currentCurrency(),
    coupon: coupon.value,

    usePoints: 0,
    earnPoints: 0,

  });
});

const amount = computed(() => {
  const base = serverAmount.value ?? localEstimate.value;
  if (!base || !usePoints.value || !serverAmount.value || pointsQuote.value?.state !== "AVAILABLE"
      || pointsQuote.value.basePayMinor !== serverAmount.value.payableMinor) return base;
  return { ...base, payableMinor: base.payableMinor - pointsQuote.value.deductMinor,
    pointsDeductMinor: pointsQuote.value.deductMinor, pointsUsed: pointsQuote.value.pointsUsed };
});

/**
 * 影响金额的任何一项变了就重新问后端 —— 少问一次就会显示上一次的价。
 *
 * ⚠️ **每次发请求领一个号，回来时对不上号就整份丢掉。**
 * 没有这道闸的时候，改地址、换券连点两下，先发的那个响应后到就会盖住后发的 ——
 * 屏幕上是**上一次的价**，而页面看起来完全正常（金额有、没报错、也不转圈）。
 * 这种错只在网络慢的那一台手机上出现，本机永远复现不了。
 */
/**
 * 把预览回来的子单按**取货点**归并。
 *
 * 两家配到同一个点时合并成一组 —— 按商家分组会让买家以为要跑两趟，
 * 而他只需要去一个地方。没配到点的那几家单列，付款前就标出来。
 */
function applyPickupGroups(subs: Array<{
  merchantName?: string;
  store?: { storeName?: string | null } | null;
  pickupNo?: string;
  pickupName?: string;
  pickupDistanceM?: number | null;
}>) {
  if (!needPickup.value) {
    pickupGroups.value = [];
    pickupMissing.value = [];
    return;
  }
  const byPoint = new Map<string, {
    pickupNo: string;
    pickupName: string;
    merchants: string[];
    distanceM?: number | null;
  }>();
  const missing: string[] = [];
  for (const sub of subs) {
    // 一组一家门店（ADR-031）：说门店名，同主体两家店才分得开
    const name = sub.store?.storeName || sub.merchantName || "";
    if (!sub.pickupNo) {
      missing.push(name);
      continue;
    }
    const g = byPoint.get(sub.pickupNo)
      ?? {
        pickupNo: sub.pickupNo,
        pickupName: sub.pickupName ?? sub.pickupNo,
        merchants: [],
        distanceM: sub.pickupDistanceM,
      };
    g.merchants.push(name);
    byPoint.set(sub.pickupNo, g);
  }
  pickupGroups.value = [...byPoint.values()];
  pickupMissing.value = missing;
}

/**
 * 上一次还在、这一次没了的活动（待办设计 P5）：活动刚结束或配额刚用完。
 * 金额会自己变，但**不说为什么变**的话，他会以为页面算错了。第一次预览不比（没有「上一次」）。
 */
const endedNotice = ref("");
function endedActivities(before: DiscountLine[], after: DiscountLine[]): string {
  const now = new Set(after.filter((d) => d.kind === "ACTIVITY").map((d) => d.name));
  const gone = before.filter((d) => d.kind === "ACTIVITY" && !now.has(d.name)).map((d) => d.name);
  return gone.length ? String(t("confirm.activityEnded", { name: gone.join("、") })) : "";
}

/**
 * 后端预览说送不到的商家（P6）。与上面端上算的那份**取并集** ——
 * 端上那份靠 capability 里的门店坐标，拿不到时就判不出；后端那份是建单时真正拦的口径。
 */
const serverOutOfRange = ref<string[]>([]);
const outOfRangeNames = computed(() => [
  ...new Set([...outOfRange.value.map((m) => m.merchantName), ...serverOutOfRange.value]),
]);

/** 换配送方式：配送方式是在购物车里按分组选的，回去那一页换 */
function changeFulfillment() {
  uni.navigateBack();
}

/**
 * 库存变少了：数量**自动压到上限**，并说一句（待办设计 P6）。
 * 等提交时报「库存不足」的话，他要自己猜该改成几件。
 * 上限为 0 的不动 —— 那是卖完了，交给提交那一刻去说，别悄悄把整行删掉。
 */
const clampNotice = ref("");
function clampToMax(): boolean {
  let changed = false;
  const next = items.value.map((it) => {
    const max = maxQtyOf.value[it.skuNo];
    if (max != null && max > 0 && it.qty > max) {
      changed = true;
      clampNotice.value = String(t("confirm.qtyClamped", { name: it.title, n: max }));
      return { ...it, qty: max };
    }
    return it;
  });
  /*
   * **只在真的压了数量时才赋值。**
   *
   * 此前是无条件 `items.value = items.value.map(...)` —— 没压也换一个新数组。
   * 而问价 / 能力 / 积分三个 watch 的 getter 都返回新数组（`[items.value.length, …]`），
   * Vue 比的是**引用**不是内容，每次赋值都判成「变了」：
   * 预览成功 → 这里重写 items → 三个 watch 同时再打 preview / capability / 券 → 预览成功 → ……
   * 2026-10-09 线上同一分钟三个接口都是 401 次，金额永远「计算中…」，所有买家都中。
   */
  if (changed) items.value = next;
  return changed;
}

/**
 * 优惠选项与最省组合（优惠券全链路梳理 批 2）。来自预览；老后端 / mock 没给时为空，面板回落到只读的活动列表。
 */
const offers = ref<CheckoutOffers | null>(null);
/** 顾客对每家店活动的选择：商家号 → 活动号 或 ACTIVITY_NONE。空 = 全部按最优 */
const activityChoices = ref<Record<string, string>>({});
/**
 * 顾客自己动过券或活动没有。**没动过就照系统建议的最省组合来**（Q2：进来先看到最低价），
 * 动过就不再替他改 —— 他明确选了的，下一次预览不能悄悄换回去。
 */
const touched = ref(false);

/**
 * 「最省组合」这一轮套过没有。**只自动套一次** —— 理由见 {@link refreshAmount} 里那段注释。
 * 车里的货（含数量）或履约方式变了才重新给一次建议，由下面那个 watch 重置。
 */
const suggestionApplied = ref(false);

/*
 * 门店不再由端上传（ADR-031）：商品只属于一家门店，后端按商品定门店。
 * 此前这里带着「这个主体逛的是哪家店」，同主体两家店各卖各的货时整单被落到一家店 ——
 * 2026-10-09 盐在粮油、柿子在鲜果，盐的预览 70076 已下架，运费退回本地估算的 6 元。
 */

/**
 * 段标识 → 回传给后端的那一对（商家号 + 门店号）。段标识有门店时就是门店号（见 MerchantSegment），
 * 后端先按门店号认，老后端只认商家号。
 */
function choiceTarget(key: string): { merchantNo: string; storeNo?: string } {
  const seg = merchantSegments.value.find((m) => m.merchantNo === key);
  if (!seg?.storeNo) return { merchantNo: key };
  return { merchantNo: seg.items[0]?.merchantNo || key, storeNo: seg.storeNo };
}

/** 段标识对应的段头（门店名；老后端回落商家名）。活动面板一单多家店时写在每家前面 */
function segmentName(key: string, fallback: string): string {
  return merchantSegments.value.find((m) => m.merchantNo === key)?.merchantName || fallback;
}

function choicesPayload(): ActivityChoice[] | undefined {
  const e = Object.entries(activityChoices.value);
  return e.length ? e.map(([key, activityNo]) => ({ ...choiceTarget(key), activityNo })) : undefined;
}

function addressChoicesPayload() {
  const entries = Object.entries(addressOverrides.value).filter(
    ([, v]) => v && v !== addressId.value,
  );
  return entries.length
    ? entries.map(([key, addressId]) => ({ ...choiceTarget(key), addressId }))
    : undefined;
}

/**
 * 把系统建议的组合套上去。套了返回 true（券号或活动选择变了，watch 会再问一次价）。
 * 建议与当前选择无关（后端从头枚举），所以套一次之后下一次预览给的还是同一组，不会来回跳。
 */
function applySuggestion(o: CheckoutOffers | null | undefined): boolean {
  if (!o) return false;
  const wantCoupon = o.suggestedCouponNo ?? "";
  // 按段标识存（有门店用门店号），与面板、回传同一个键
  const wantChoices = Object.fromEntries(o.suggestedChoices.map((c) => [c.storeNo || c.merchantNo, c.activityNo]));
  const same = wantCoupon === couponNo.value
    && JSON.stringify(wantChoices) === JSON.stringify(activityChoices.value);
  if (same) return false;
  couponNo.value = wantCoupon;
  activityChoices.value = wantChoices;
  return true;
}

/** 面板里选了某家店的某个活动（或不参加） */
function chooseActivity(merchantNo: string, activityNo: string) {
  touched.value = true;
  activityChoices.value = { ...activityChoices.value, [merchantNo]: activityNo };
}

/** 当前组合比最省组合少省多少。顾客自己选了不划算的组合时，面板里给一句「换回最省」 */
const missedSaving = computed(() => {
  const o = offers.value;
  if (!o || !touched.value || !amount.value) return 0;
  return Math.max(0, o.suggestedDiscountMinor - (amount.value.discountMinor ?? 0));
});

/** 换回系统建议的最省组合 */
function useSuggestion() {
  touched.value = false;
  applySuggestion(offers.value);
}

let amountSeq = 0;
async function refreshAmount() {
  if (!items.value.length) {
    serverAmount.value = null;
    discountLines.value = [];
    amountPending.value = false;
    return;
  }
  const token = user.token;
  const seq = ++amountSeq;
  amountPending.value = true;
  try {
    const p = await api.orderPreview({
      items: items.value.map((it) => ({ goodsNo: it.goodsNo, skuNo: it.skuNo, qty: it.qty })),
      fulfillment: fulfillment.value,
      // **不传 pickupNo**：点由后端配。传一个端上挑的，等于让数组顺序决定佣金归谁
      addressId: needAddress.value ? addressId.value : undefined,
      addressChoices: needAddress.value ? addressChoicesPayload() : undefined,
      couponNo: couponNo.value || undefined,
      payMode: payMode.value,

      usePoints: 0,

      appointmentAt: appointmentAt.value,
      groupNo: groupNo.value || undefined,
      openGroup: openGroup.value || undefined,
      activityChoices: choicesPayload(),
    });
    if (seq !== amountSeq || user.token !== token) return;
    serverAmount.value = p.amount;
    storeZones.value = (p.subOrders ?? []).map((s) => s.store?.timeZone);
    storeNos.value = (p.subOrders ?? []).map((s) => s.store?.storeNo ?? "");
    endedNotice.value = endedActivities(discountLines.value, p.discountLines ?? []);
    discountLines.value = p.discountLines ?? [];
    serverOutOfRange.value = p.outOfRange ?? [];
    offers.value = p.offers ?? null;
    /*
     * 没动过就照最省组合来：套上之后 watch 会再问一次价，这一次的结果就不必往下渲染了。
     *
     * **只套一次**（`suggestionApplied`）。服务端的建议是<b>相对当前组合</b>算的：套上 A 之后
     * 它可能转而建议 B、套上 B 又建议回 A。而「套一次」就改 `couponNo` / `activityChoices`，
     * 那正是重新问价的 watch 依赖 —— 于是预览把自己喂成死循环。
     *
     * 2026-10-09 线上实测：一个买家的结算页 **401 次预览/分钟**，金额永远停在「计算中…」，
     * 价看不到、也点不下去（`amountPending` 被每一次新调用重新置真，`finally` 里
     * `seq === amountSeq` 永远不成立）。车里的货或履约方式变了才重新建议一次。
     */
    if (!touched.value && !suggestionApplied.value && applySuggestion(p.offers)) {
      suggestionApplied.value = true;
      return;
    }
    // 上限只有后端算得准；没给的行不设限（宁可提交时拦，也不要凭旧数挡人）
    maxQtyOf.value = Object.fromEntries(
      (p.items ?? []).filter((i) => i.maxQty != null).map((i) => [i.skuNo, i.maxQty as number]),
    );
    limitOf.value = Object.fromEntries((p.items ?? []).map((i) => [i.skuNo, i]));
    if (clampToMax()) {
      // 压过数量就要按新数量再问一次价 —— 否则屏幕上是旧数量的金额
      void refreshAmount();
      return;
    }
    amountStale.value = false;
    // 券的可用性跟着金额走（门槛按这一单的商品额算），所以预览成功就重算一次
    void loadCouponBest();
    applyPickupGroups(p.subOrders ?? []);
    return true;
  } catch (e) {
    if (seq !== amountSeq || user.token !== token) return;
    /*
     * 他选的活动此刻不成立了（结束了、配额刚用完）：清掉选择、说一句、重新按最省组合问一次。
     * 不静默换 —— 后端也不会替他换（40035）。
     */
    if (e instanceof ApiError && e.code === ACTIVITY_CHOICE_UNAVAILABLE) {
      activityChoices.value = {};
      touched.value = false;
      uni.showToast({ title: String(t("confirm.failActivity")), icon: "none" });
      return;
    }
    // 预览失败不挡下单：兜底显示本地估算，真实金额在提交时由后端定 —— 但要说出来
    serverAmount.value = null;
    discountLines.value = [];
    amountStale.value = true;
  } finally {
    if (seq === amountSeq) amountPending.value = false;
  }
}

// 换了门店（或刚拿到时区）才重取，改数量、换券不用
watch(() => [needAppointment.value, storeOffset.value, storeNos.value.join(",")].join("|"), () => {
  schedules.value = null;
  void refreshSchedule();
});

/**
 * 能力提示与金额分开问：金额随优惠、地址、履约方式变，能力只随**车里有谁**变。
 * 合成一个请求的话，改一次地址就会把三次能力查询也重跑一遍。
 */
let capabilitySeq = 0;
async function refreshCapability() {
  if (!items.value.length) {
    capability.value = null;
    return;
  }
  const token = user.token;
  const seq = ++capabilitySeq;
  try {
    const cap = await api.orderCapability({
      items: items.value.map((it) => ({ goodsNo: it.goodsNo, skuNo: it.skuNo, qty: it.qty })),
      fulfillment: fulfillment.value,
      // 不传 pickupNo：由后端按地址逐个商家配（与 preview 同一套规则）
      // 落哪家店决定能怎么付（门店级当面付开关），所以门店偏好也要带
    });
    // 同 refreshAmount：过期响应整份丢掉，否则「改成快递」之后
    // 迟到的自提能力会把当面付那个选项又放回屏幕上
    if (seq !== capabilitySeq || user.token !== token) return;
    capability.value = cap;
    return true;
  } catch {
    if (seq !== capabilitySeq || user.token !== token) return;
    // 拿不到就不提示，但**不拦下单**：接口挂了是我们的问题，不该变成他买不了
    capability.value = null;
  }
}

/**
 * 积分能不能抵、抵多少、不能抵是为什么 —— **一次问清，判据全在后端**。
 *
 * 与能力提示分开问：这个随支付方式与金额变（线下是否可抵是平台开关，
 * 上限按券后金额算），而能力只随车里有谁变。
 */
let pointsSeq = 0;
async function refreshPoints() {
  const seq = ++pointsSeq;
  const token = user.token;

  if (!config.flag("points", false) || !items.value.length) {
    pointsQuote.value = null;
    pointBalance.value = 0;
    usePoints.value = false;
    pointsPending.value = false;
    return;
  }
  pointsPending.value = true;
  try {
    const d = await api.orderPointsQuote({
      items: items.value.map((it) => ({ goodsNo: it.goodsNo, skuNo: it.skuNo, qty: it.qty })),
      fulfillment: fulfillment.value,
      addressId: needAddress.value ? addressId.value : undefined,
      addressChoices: needAddress.value ? addressChoicesPayload() : undefined,
      couponNo: couponNo.value || undefined,
      payMode: payMode.value,
      usePoints: Number.MAX_SAFE_INTEGER,
      appointmentAt: appointmentAt.value,
      groupNo: groupNo.value || undefined,
      openGroup: openGroup.value || undefined,
      activityChoices: choicesPayload(),
    });
    if (seq !== pointsSeq || user.token !== token) return;
    pointsQuote.value = d;
    pointBalance.value = d.state === "AVAILABLE" ? d.pointsUsed : 0;
  } catch {
    if (seq !== pointsSeq || user.token !== token) return;
    pointsQuote.value = null;
    pointBalance.value = 0;
  } finally {
    if (seq === pointsSeq && user.token === token) pointsPending.value = false;
  }
}

/*
 * 下面三个 watch 的 getter 一律**返回字符串**。
 *
 * 返回数组（`[items.value.length, …]`）时，Vue 对 getter 的结果按**引用**比较，新数组恒「变了」——
 * 于是任何一次与它无关的 items 重写都会把三个接口一起再打一遍。
 * 2026-10-09 clampToMax 无条件重写 items，preview / capability / 券三个接口同一分钟各 401 次，
 * 结算页金额永远「计算中…」。字符串按值比较，只有真正关心的东西变了才触发。
 */
watch(
  // 跟 skuNo 列表而不是件数：件数不变但换了货也要重新问价。数量变化由 setQty 自己调 refreshAmount
  () => [items.value.map((it) => it.skuNo).join(","), fulfillment.value, couponNo.value, usePoints.value,
    addressId.value, appointmentAt.value, payMode.value, JSON.stringify(activityChoices.value)].join("|"),
  () => void refreshAmount(),
  { immediate: true },
);

/*
 * 重新给一次「最省组合」的时机：**车里的货（含数量）或履约方式变了**。
 *
 * 刻意<b>不</b>跟 `couponNo` / `activityChoices` —— 那两个正是建议自己写进去的，
 * 跟了就等于「套上就重置、重置又套」，死循环原样回来（见 refreshAmount 里那段）。
 */
watch(
  // **返回字符串，不返回数组**：getter 返回新数组时 Vue 按引用比较，每次都判「变了」（clampToMax 那次事故）
  () => `${items.value.map((it) => `${it.skuNo}x${it.qty}`).join(",")}|${fulfillment.value}|${payMode.value}`,
  () => {
    /*
     * 付款方式也算：第一次预览发出时能力接口还没回来，payMode 只能按线上付，
     * 服务端据此建议了平台券；能力回来变成当面付后那张券被摘掉，
     * 而按当面付算的最省组合（比如商家券）不重置这把闸就永远套不上。
     */
    suggestionApplied.value = false;
  },
);

/*
 * 跟车里的商品**与履约方式**变。
 *
 * 原先只跟商品 —— 那时能力提示只有开票与额度，改地址换券确实不影响。
 * 现在多了 `usablePayModes`，而它跟履约方式走（快递没有当面收款的那一刻，
 * 自提点自提也不行 —— 自提点不是卖家）。漏掉这个依赖的表现是：
 * 用户从自提改成快递，「当面付」那个选项还留在屏幕上，点下去被 80011 拒。
 * 换券与改地址仍然不影响，所以它们不在这里。
 */
watch(
  () => [items.value.map((it) => it.skuNo).join(","), fulfillment.value].join("|"),
  () => void refreshCapability(),
  { immediate: true },
);

// 积分试算跟支付方式与券走 —— 线下能否抵是平台开关，上限按券后金额算
watch(
  () => [user.token, config.flag("points", false), items.value.map((it) => `${it.skuNo}x${it.qty}`).join(","), fulfillment.value,
    payMode.value, couponNo.value, addressId.value, appointmentAt.value,
    JSON.stringify(activityChoices.value), JSON.stringify(addressOverrides.value)].join("|"),
  () => void refreshPoints(),
  { immediate: true },
);

/**
 * 提交不了是**为什么**。空串 = 提交得了。
 *
 * ⚠️ **这一条与 `canSubmit` 必须是同一份判据**，不是两套并排的 if ——
 * 灰按钮此前有五种原因而屏幕上一个字都没有：他看得见按钮点不动，
 * 却不知道该改哪儿。分成两份写的话，第六个条件加进 `canSubmit` 时
 * 这里不会跟着变，于是又回到「灰着，不说话」。
 *
 * 顺序按「他能立刻动手改的」在前：地址、时段是他自己能补的；
 * 支付方式与额度得换商品或者等商家。
 */
const submitBlockedReason = computed(() => {
  if (!items.value.length) return String(t("confirm.emptyItems"));
  if (needAddress.value && !address.value) return String(t("confirm.whyNoAddress"));
  if (needAppointment.value && appointmentBlocked.value) return appointmentBlocked.value;
  if (needAppointment.value && !appointmentAt.value) return String(t("confirm.whyNoSlot"));
  if (outOfRangeNames.value.length) return String(t("confirm.whyOutOfRange"));
  if (noPayMethod.value) return String(t("confirm.whyNoPayMethod"));
  if (quotaBlocked.value.length) return String(t("confirm.whyQuota"));
  /*
   * 金额还在算：按钮上那个「立即支付 ¥X」是上一次预览的数。线上付带 auto=1 会直接拉起微信付款面板，
   * 买家看着 ¥X 付出去的却是服务端算的另一个数。放最后 —— 它是瞬时的，前面那些才是他要动手改的。
   */
  if (amountPending.value || (usePoints.value && (pointsPending.value || !serverAmount.value
      || pointsQuote.value?.state !== "AVAILABLE"
      || pointsQuote.value.basePayMinor !== serverAmount.value.payableMinor)))
    return String(t("confirm.calculating"));
  return "";
});

const canSubmit = computed(() => !submitBlockedReason.value && !submitting.value && !revalidating.value);

/** 地址簿这次没取到。**与「一条地址都没存过」是两件事** */
const addressFailed = ref(false);
/** 券没取到。**与「无可用券」是两件事** —— 后者会让顾客直接付全价 */
const couponFailed = ref(false);

async function loadAddresses() {
  const token = user.token;
  // 拉挂了 `addresses` 停在空，下面那个 `v-else` 就渲染成「选择收货地址 · 添加」——
  // 顾客会去新建一条，进去发现自己明明存过几条
  try {
    const next = await api.addressList();
    if (user.token !== token) return;
    addresses.value = next;
    addressFailed.value = false;
  } catch {
    addressFailed.value = true;
    return;
  }
  if (!addressId.value) {
    addressId.value =
      addresses.value.find((a) => a.isDefault)?.addressId ??
      addresses.value[0]?.addressId ??
      "";
  }
  return true;
}

/** 金额卡里逐条列的只有活动 —— 券那一笔由券那一行自己说（见模板里的注释） */
const activityLines = computed(() => discountLines.value.filter((d) => d.kind === "ACTIVITY"));

/** 服务端算出来的券减了多少；没有明细时回落到端上估算 */
const couponLineMinor = computed(() => {
  const lines = discountLines.value.filter((d) => d.kind === "COUPON");
  return lines.length ? lines.reduce((n, d) => n + d.amountMinor, 0) : null;
});

/**
 * 金额卡里那一行「优惠」右侧显示什么。
 *
 * <p>把「活动 -X · 券 -Y / N 张券可用」拼成一句话 —— 这一行既是账本合计，
 * 也是入口（点开是同一个面板）。规则：
 * <ul>
 *   <li>选了券：显示「活动 -X · 券「名」-Y」；没活动就只说券那一段；</li>
 *   <li>没选券但有活动：显示「活动 -X · N 张券可用」；没有可用券就只说活动；</li>
 *   <li>都没有：显示「N 张券可用 / N 张券本单不可用 / 无可用」，仍然可点；</li>
 *   <li>取券失败：显示「加载失败」，也可点。</li>
 * </ul>
 * `tinted` 决定右侧是不是走 is-danger 的暗红。
 */
const offerSummary = computed<{ text: string; tinted: boolean }>(() => {
  const activityTotal = activityLines.value.reduce((n, d) => n + d.amountMinor, 0);
  const couponAmt = coupon.value
    ? (couponLineMinor.value ?? couponDiscount(coupon.value, goodsMinor.value))
    : 0;
  const parts: string[] = [];
  if (activityTotal > 0) parts.push(String(t("confirm.offerActivity", { p: money(activityTotal) })));
  if (couponAmt > 0 && coupon.value) {
    parts.push(String(t("confirm.offerCouponUsed", { name: coupon.value.title, p: money(couponAmt) })));
  }
  if (parts.length) return { text: parts.join(" · "), tinted: true };
  if (couponFailed.value) return { text: String(t("common.loadFailed")), tinted: false };
  if (usableCoupons.value.length) {
    return { text: String(t("confirm.couponAvailable", { n: usableCoupons.value.length })), tinted: false };
  }
  if (couponTotal.value) {
    return { text: String(t("confirm.couponNoneUsable", { n: couponTotal.value })), tinted: false };
  }
  return { text: String(t("confirm.noCouponAvailable")), tinted: false };
});

/** 「活动「abc」」「券「新人首单券」」—— 一眼看出这一条是什么减的 */
function discountLabel(d: DiscountLine): string {
  return String(t(d.kind === "COUPON" ? "confirm.fromCoupon" : "confirm.fromActivity", { name: d.name }));
}

/** 「09-30」。券行与选择弹层共用 —— 两处写法不一样会让人以为是两个日期 */
function mmdd(ms: number): string {
  const d = new Date(ms);
  return `${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
}

/** 券面板开着没有。**不用 pick 弹层** —— 那个只给得出一行字，说不出门槛、到期、为什么不能用 */
const couponPanel = ref(false);
/** 最优券试算的结果：能用的、不能用的（带原因）、最划算的那张 */
const couponBest = ref<CouponBestResult | null>(null);
/** 这一单自动生效的活动（不用选）。来自预览的优惠明细 */
const autoActivities = computed(() => discountLines.value.filter((d) => d.kind === "ACTIVITY"));

/** 券包里一共几张（可用 + 不可用）。**「有券但都用不了」要说出来**，否则用户以为券丢了 */
const couponTotal = computed(
  () => (couponBest.value?.usable.length ?? 0) + (couponBest.value?.unusable.length ?? 0),
);

/**
 * 不可用的原因，**说人话**。
 *
 * <p>后端给的 `reason` 是硬编码中文，且门槛那句以「分」为单位（「还差 2000 分」）——
 * 照搬上去买家看不懂，英文与阿语用户还会看到中文。所以按 `code` 出文案、
 * 自己格式化金额；**拿不到 code 才回落原句**（老后端、或将来新增的原因）。
 */
function unusableText(u: { reason: string; code?: string | null; gapMinor?: number | null }): string {
  if (u.code === "BELOW_THRESHOLD" && u.gapMinor != null) {
    return String(t("confirm.couponGap", { p: money(u.gapMinor) }));
  }
  if (u.code === "EXPIRED") return String(t("confirm.couponExpired"));
  if (u.code === "NOT_STARTED") return String(t("confirm.couponNotStarted"));
  return u.reason;
}

/** 券的一行说明：范围 · 门槛 · 到期 —— 这就是「券的具体信息」 */
function couponMeta(u: UserCoupon): string {
  const c = u.coupon;
  return [
    c.scopeDesc || String(t("coupon.scopeAll")),
    c.thresholdMinor ? String(t("coupon.threshold", { p: money(c.thresholdMinor) })) : "",
    String(t("coupon.until", { d: mmdd(c.endAt) })),
  ].filter(Boolean).join(" · ");
}

async function loadCouponBest() {
  const token = user.token;
  try {
    const best = await api.couponBest(
      items.value.map((it) => ({ goodsNo: it.goodsNo, skuNo: it.skuNo, qty: it.qty })),
    );
    if (user.token !== token) return;
    couponBest.value = best;
    couponFailed.value = false;
  } catch {
    if (user.token === token) couponFailed.value = true;
  }
}

function chooseCoupon(no: string) {
  touched.value = true;
  couponNo.value = no;
  couponPanel.value = false;
}

async function pickCoupon() {
  /*
   * **总是打开面板**，哪怕一张能用的都没有。
   *
   * 此前这儿是「没有可用券就 return」——于是那一行灰着、点了没反应，
   * 而券包里明明有券的人会以为券没了。面板里会把「有几张、为什么用不了」说清楚。
   */
  if (couponFailed.value || !couponBest.value) {
    await loadCouponBest();
  }
  couponPanel.value = true;
}

function backToCart() {
  uni.switchTab({ url: ROUTES.cart });
}

const pickingForMerchant = ref("");

function gotoAddress() {
  pickingForMerchant.value = "";
  uni.navigateTo({ url: `${ROUTES.address}?picking=1` });
}

function gotoAddressFor(merchantNo: string) {
  pickingForMerchant.value = merchantNo;
  uni.navigateTo({ url: `${ROUTES.address}?picking=1` });
}

/** 券相关的错误码：撞上它们要把券摘掉重算，否则再点一次还是同一个错 */
const COUPON_ERRORS = new Set([40001, 40002]);
/** 与后端 ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE 同号：顾客选的活动此刻不成立了 */
const ACTIVITY_CHOICE_UNAVAILABLE = 40035;
/** 时段约满（80014）、停约或已开始（80015） */
const SLOT_ERRORS = new Set([80014, 80015]);

/**
 * 建单失败时**说清是哪一条变了**（执行计划 B4）。
 *
 * <p>此前一律 toast 后端那句话。后端的话是对的，但它面向的是「这次请求为什么被拒」，
 * 而买家要知道的是「我现在该改什么」：库存变少了就去改数量，券失效了就重选一张。
 *
 * <p>**认不出的码回落后端原句** —— 编一句「提交失败，请重试」等于把真正的原因藏掉。
 */
function submitFailText(e: unknown): string {
  const code = e instanceof ApiError ? e.code : 0;
  if (code === 20001 || code === 20005) return String(t("confirm.failStock"));
  if (COUPON_ERRORS.has(code)) return String(t("confirm.failCoupon"));
  if (code === 20003) return String(t("confirm.failRange"));
  if (SLOT_ERRORS.has(code)) return String(t("confirm.failSlot"));
  if (code === ACTIVITY_CHOICE_UNAVAILABLE) return String(t("confirm.failActivity"));
  return (e as Error).message;
}

async function submit(fromGesture = false) {
  if (!user.isPhoneLogin || !canSubmit.value || !pageActive) return;
  if (needAppointment.value && appointmentAt.value! <= Date.now()) {
    // 页面放着的时候时段开始了
    loseSlot();
    void refreshSchedule();
    uni.showToast({ title: String(t("confirm.failSlot")), icon: "none" });
    return;
  }
  const generation = pageGeneration;
  const token = user.token;
  const current = () => pageActive && pageGeneration === generation && user.token === token;
  submitting.value = true;
  try {
  /*
   * **线下付款的单：就在这一次点击里问订阅授权**（TDD-物流模块 批 4 · TDD-微信订阅消息优先 AC7）。
   * 问哪几个按履约方式定（快递三个节点 / 开始配送 / 到货，拼团再加团结果）—— 见 orderSubscribeTmpls。
   *
   * 必须排在下面任何一个 await 前面 —— 微信只认用户点击当下调起的授权框，隔一次 await 就弹不出来
   * （支付页原来就是这么失效的）。线上付款的单这里不问：支付页在支付回调那一刻问。
   * 不等它：授权框与下单各走各的，结果出来再上报；这一单没下成，额度留给下一单。
   */
  if (payMode.value === PAY_MODE.OFFLINE && fromGesture) {
    void requestSubscribe(orderSubscribeTmpls(fulfillment.value, { offline: true, grouped: grouped.value }))
      .then((r) => {
        if (r.accepted.length) void api.subscribeReport(r.accepted, true);
        if (r.rejected.length) void api.subscribeReport(r.rejected, false);
      });
  }
  /*
   * **自提单必须先有归属。**
   *
   * 附近没开通的用户现在不再被强制推去选社区页（他会留在首页先逛），
   * 于是「没绑归属」会一路走到这里。不拦的话后端回 70025「请先选择自提点」——
   * 一句正确但没有出口的话：他站在结算页，不知道去哪儿选。
   *
   * 这里把他直接送到选社区页，那页有「查看全部已开通社区」的出路。
   */
  /*
   * **不再拦「你还没选自提点」** —— 买家已经不选点了（点由后端按地址匹配）。
   * 真正会挡住他的是「这一带配不出点」，那时后端点名是哪一家，
   * 而这里拦的话只会把他送去一个已经没有选择功能的页面。
   */
  /*
   * **顶栏跟定位，那这里就必须有一道闸**（M9）。
   *
   * 顶栏回答的是「我在看哪一带的货」，而快递能送到任何地方 —— 所以浏览按位置走、
   * 收货按地址走，两件事各管各的，没有冲突。
   *
   * <b>但自提与社区配送仍然与聚落绑死</b>：那两种履约方式下，
   * 「在这儿看得到」不等于「能送到你那条地址」。人在公司逛、货寄回家，
   * 是这个品类最常见的用法 —— 不拦的话他会下一单送不到的，
   * 而界面上一点痕迹都没有（顶栏写的是公司，地址写的是家，两行都对）。
   *
   * 拦但不禁止：说清楚再让他自己定。他可能就是要寄到公司。
   */
  if (!(await confirmPlaceMismatch()) || !current()) return;
  if (needPickup.value && pickupMissing.value.length) {
    uni.showToast({
      title: String(t("confirm.pickupNoneFor", { names: pickupMissing.value.join("、") })),
      icon: "none",
      duration: 3000,
    });
    return;
  }
  /*
   * **没有手机号就先要一个。**
   *
   * 静默登录建出来的账号没有手机号，而这一单之后要联系他：
   * 自提点到货发通知、配送打电话。等到那时候才发现没号，货已经在路上了。
   *
   * 弹在这一刻而不是启动时：现在他手里有一车东西、正要付钱，
   * 「为什么要我的号」不用解释 —— 而启动时问是最典型的劝退。
   */
    const body = {
      items: items.value.map((it) => ({
        goodsNo: it.goodsNo,
        skuNo: it.skuNo,
        qty: it.qty,
      })),
      fulfillment: fulfillment.value,
      // 同上：点由后端配
      addressId: needAddress.value ? addressId.value : undefined,
      addressChoices: needAddress.value ? addressChoicesPayload() : undefined,
      couponNo: couponNo.value || undefined,
      payMode: payMode.value,

      usePoints: usePoints.value ? pointsQuote.value?.pointsUsed ?? 0 : 0,

      activityChoices: choicesPayload(),
      remark: remark.value || undefined,
      appointmentAt: appointmentAt.value,
      appointmentSlotNo: appointmentSlotNo.value,
      groupNo: groupNo.value || undefined,
      openGroup: openGroup.value || undefined,
    };
    /*
     * **幂等键按「这一单的内容」认，不按「这一次点击」认。**
     *
     * 此前这里每次 submit() 现生成一个随机键 —— 注释写着「重复点击提交的是同一个 key」，
     * 实际只在同一次调用里成立。于是绑完手机号自动提交一单、他退回来再点一次，
     * 就是两张一模一样的待付款单（2026-09-18 真机，13 秒内 SO…001389 / SO…005683）。
     * 内容相同 → 同一个键 → 后端回放同一单；内容一变就是新单。寿命与清理见 checkout-key.ts。
     */
    const fingerprint = JSON.stringify(body);
    const order = await api.createOrder({ ...body, idempotencyKey: checkoutKey(fingerprint) });
    checkoutKeyBoundTo(fingerprint, order.payDeadlineAt);
    if (!current()) return;
    await cart.load();
    if (!current()) return;
    /*
     * **线上支付：一次点击到微信面板**（执行计划 B3）。带 `auto=1` 过去，
     * 收银台页加载完直接拉起支付 —— 用户不必再点第二次「立即支付」。
     * 当面付没有「拉起」这一步，照旧落到收银台页让他看单。
     */
    const auto = payMode.value === PAY_MODE.ONLINE && order.status === "WAIT_PAY" ? "&auto=1" : "";
    uni.redirectTo({ url: `${ROUTES.pay}?orderNo=${order.orderNo}${auto}` });
  } catch (e) {
    if (!current()) return;
    uni.showToast({ title: submitFailText(e), icon: "none" });
    // 券出问题就当场摘掉并重算：留着那张券，他再点一次还是同样的错
    if (e instanceof ApiError && COUPON_ERRORS.has(e.code)) {
      couponNo.value = "";
      void refreshAmount();
    }
    if (e instanceof ApiError && SLOT_ERRORS.has(e.code)) {
      loseSlot();
      void refreshSchedule();
    }
  } finally {
    submitting.value = false;
  }
}

/**
 * 拼团：从团页来的带团号（参团），从商品页「开团」来的带 openGroup。
 * 只是把意图带给后端 —— 团价、团还能不能参、开团建团，全在后端判；预览就按团价算。
 */
const groupNo = ref("");
const openGroup = ref(false);
const grouped = computed(() => !!groupNo.value || openGroup.value);

onLoad((q) => {
  groupNo.value = (q?.groupNo as string) || "";
  openGroup.value = q?.openGroup === "1";
  fulfillment.value = (q?.fulfillment as FulfillmentType) || FULFILLMENT.PICKUP;
  appointmentAt.value = q?.appointmentAt ? Number(q.appointmentAt) : undefined;
  appointmentSlotNo.value = (q?.appointmentSlotNo as string) || undefined;

  // 来源两种：购物车按履约方式分组结算 / 详情页立即购买（skus 参数指定）
  const only = (q?.skus as string) || "";
  const wanted = only ? new Set(only.split(",")) : null;
  items.value = cart.validItems.filter(
    (it) => it.fulfillment === fulfillment.value && (!wanted || wanted.has(it.skuNo)),
  );
});

/**
 * 回到这一页时**重取地址簿并接住选中的那条**。两件事缺一不可：
 *
 * <ul>
 *   <li><b>重取</b> —— 用户可能在地址簿里新增了一条，不重取这里根本没有它；
 *   <li><b>接住</b> —— `addressId` 首次进页就有值了（默认地址），
 *       `loadAddresses` 里那条 `if (!addressId.value)` 回落轮不到，
 *       不显式改就等于他刚才白选了一次。
 * </ul>
 *
 * <p>此前这一页只有 `onMounted`，两件事都没发生：选完返回，页面显示的还是原来那条 ——
 * 而地址簿那边**已经把他的默认地址改掉了**。两个缺陷叠在一起，看起来像
 * 「生效了，只是慢了一步」（下一次进结算页确实会显示新的那条），所以一直没人报。
 *
 * <p>`onShow` 首次进页也会触发，所以地址簿的加载**只留在这里一处**、
 * 从 `onMounted` 里撤掉，进页时不会请求两次。同一种写法在 `pages/order` 已经用着
 * （那一页也是「从别处返回时状态会变，必须重新拉」）。
 */
onShow(async () => {
  pageActive = true;
  const picked = pickedAddress.take();
  await loadAddresses();
  // 放在 load 之后：新增的那条要先进 addresses，`address` 这个 computed 才找得到它
  if (picked) {
    if (pickingForMerchant.value) {
      addressOverrides.value = { ...addressOverrides.value, [pickingForMerchant.value]: picked };
      pickingForMerchant.value = "";
    } else {
      addressId.value = picked;
    }
  }
});

async function loadAccountOffers() {
  const token = user.token;
  /*
   * `allSettled` 而不是 `all`：此前任一挂掉两条都静默没了 ——
   * 券那一行显示「无可用券」，而顾客明明有券；积分抵扣那一行直接不出现。
   * 两件事互不相干，一条挂了不该带走另一条。
   */
  /*
   * **券走「我的券」，不走领券中心**（TDD-C端我的券接真接口）。
   * 领券中心回答的是「现在能领哪些」—— 活动下架 / 抢光 / 过了可领期之后，
   * 用户手里那张就从返回里消失，结算页于是说「无可用券」，而他明明有。
   */
  const [c] = await Promise.allSettled([api.myCoupons()]);
  if (user.token !== token) return;
  if (c.status === "fulfilled") coupons.value = c.value;
  couponFailed.value = c.status === "rejected";
  return c.status === "fulfilled";
}
onMounted(loadAccountOffers);

/** Authorization has finished; retain item intent, refresh every account-owned choice and server price. */
async function onPhoneReady(result: { userChanged: boolean }) {
  loginContinuation.value = false;
  if (!user.isPhoneLogin || !pageActive || revalidating.value) return;
  revalidating.value = true;
  const generation = pageGeneration;
  const token = user.token;
  const current = () => pageActive && pageGeneration === generation && user.token === token;
  try {
  amountSeq++;
  capabilitySeq++;
  pointsSeq++;
  const before = JSON.stringify({ amount: amount.value?.payableMinor, address: addressId.value,
    fulfillment: fulfillment.value, choices: addressOverrides.value });
  if (result.userChanged) {
    addresses.value = [];
    addressId.value = "";
    addressOverrides.value = {};
    coupons.value = [];
    couponNo.value = "";
    pointBalance.value = 0;
    usePoints.value = false;
    offers.value = null;
    activityChoices.value = {};
    suggestionApplied.value = false;
    if (!(await cart.load().then(() => true, () => false))) {
      if (current()) uni.showToast({ title: String(t("common.loadFailed")), icon: "none" });
      return;
    }
  }
  if (!current()) return;
  const checks = await Promise.all([loadAddresses(), loadAccountOffers(), refreshCapability()]);
  if (!current()) return;
  await refreshPoints();
  if (!current()) return;
  const priced = await refreshAmount();
  if (!current()) return;
  // 等「换了门店就重取」那个 watch 先跑完，否则它会把这一次作废
  await nextTick();
  await refreshSchedule();
  if (!current()) return;
  if (!checks.every(Boolean) || !priced || amountStale.value || amountPending.value) {
    uni.showToast({ title: String(t("common.loadFailed")), icon: "none" });
    return;
  }
  const after = JSON.stringify({ amount: amount.value?.payableMinor, address: addressId.value,
    fulfillment: fulfillment.value, choices: addressOverrides.value });
  if (result.userChanged || before !== after || payMode.value === PAY_MODE.OFFLINE) {
    uni.showToast({ title: String(t("phoneLogin.reviewOrder")), icon: "none" });
    return;
  }
  revalidating.value = false;
  await submit();
  } finally {
    if (pageGeneration === generation) revalidating.value = false;
  }
}
function onSubmitReady(result: { userChanged: boolean }) {
  // An ordinary tap already has a formal session and may ask for subscription in this user gesture.
  if (result.userChanged || loginContinuation.value) return onPhoneReady(result);
  return submit(true);
}
</script>

<template>
  <sh-scaffold title-key="confirm.title">
    <!--
      **这一单里一件商品都没有。**
      来源两种：从购物车带过来的 sku 已经被别处删掉/下架了，或者页面被直接打开。
      此前这里是一整页空白 + 一个点不动的灰按钮 —— 看起来像页面没加载出来。
    -->
    <sh-empty v-if="!items.length" :text="String($t('confirm.emptyItems'))">
      <template #action>
        <view class="sh-btn sh-btn--sm" @tap="backToCart">{{ $t("confirm.backToCart") }}</view>
      </template>
    </sh-empty>

    <template v-else>
    <!-- 拼团单：按成团价结算；没凑齐自动全额退款 —— 付款前说清楚 -->
    <view v-if="grouped" class="txt-sub sh-notice cap">
      <text>{{ openGroup ? $t("confirm.groupOpenNote") : $t("confirm.groupJoinNote") }}</text>
    </view>
    <!--
      能力提示：**必须在付款前**说。
      三条的共同后果都是付款那一刻才炸 —— 而那时候平台既解释不清也补救不了。
      放在页首而不是靠近提交按钮：买家的注意力在这一页从上往下走，
      放在底部他会先看完金额再看到「其实付不了」。
    -->
    <view v-if="noPayMethod" class="txt-sub sh-notice sh-notice--danger cap">
      <text>{{ $t("confirm.capNoPayMethod") }}</text>
    </view>
    <view v-if="quotaBlocked.length" class="txt-sub sh-notice sh-notice--danger cap">
      <text>{{ $t("confirm.capQuotaBlocked", { names: quotaBlocked.map((m) => m.merchantName).join("、") }) }}</text>
    </view>
    <view v-if="noInvoiceMerchants.length" class="txt-sub sh-notice sh-notice--warning cap">
      <text>{{ $t("confirm.capNoInvoice", { names: noInvoiceMerchants.map((m) => m.merchantName).join("、") }) }}</text>
    </view>

    <!-- 收货信息：按履约方式变形 -->
    <view class="sh-card">
      <text class="sh-chip sh-chip--primary">{{ $t(`fulfillment.${fulfillment}`) }}</text>

      <!--
        自提：**按取货点分组，且在付款前**。
        两家配到同一个点要合并成一组 —— 按商家分会让人以为要跑两趟，
        而他只需要去一个地方。属于多个点时说清是几个。
      -->
      <view v-if="needPickup" class="recv">
        <text v-if="pickupGroups.length > 1" class="txt-caption recv__multi">
          {{ $t("confirm.pickupGroups", { n: pickupGroups.length }) }}
        </text>
        <view v-for="g in pickupGroups" :key="g.pickupNo" class="recv__group">
          <view class="sh-row sh-row--between">
            <text class="txt-strong">{{ g.pickupName }}</text>
            <!--
              **点是后端按地址配的，买家没得挑** —— 不说距离的话，
              他要到取货那天才知道有多远。没坐标（-1）就不显示，别编一个数。
            -->
            <text v-if="distanceOf(g.distanceM)" class="txt-caption">{{ distanceOf(g.distanceM) }}</text>
          </view>
          <text class="txt-caption recv__sub">{{ g.merchants.join("、") }}</text>
          <!-- 远只是提醒：顺路取两公里外的点很常见，拦下来等于替他做决定 -->
          <text v-if="isFar(g.distanceM)" class="txt-caption recv__warn">
            {{ $t("confirm.pickupFar", { d: distanceOf(g.distanceM) }) }}
          </text>
        </view>
        <!-- 配不出点的那几家：付款前就说，别等他付完钱 -->
        <text v-if="pickupMissing.length" class="txt-caption recv__warn">
          {{ $t("confirm.pickupNoneFor", { names: pickupMissing.join("、") }) }}
        </text>
        <!-- 还没算出来（首屏/改地址中）：别显示一个空块让人以为坏了 -->
        <text v-if="!pickupGroups.length && !pickupMissing.length" class="txt-caption recv__sub">
          {{ $t("confirm.pickupMatching") }}
        </text>
      </view>

      <!-- 送货上门 / 快递 -->
      <view v-else-if="needAddress" class="recv" @tap="gotoAddress">
        <!--
          **与收货地址页是同一件**（bare = 不要卡片外壳，它在这张卡里面）。
          此前两处各画一遍：那边是「列表行 + 五个动作」，这边是「姓名电话一行 +
          地址一行」—— 同一条地址在两屏上的样子不一样，用户要重新认一遍
          哪个是姓名、哪个是门牌。
        -->
        <template v-if="address">
          <biz-address-card
            :address="address"
            bare
            :more="String($t('confirm.change'))"
            @tap="gotoAddress"
            @fix="gotoAddress"
          ></biz-address-card>
          <!--
            送不到要**点名是哪一家**。只说「超出配送范围」的话，
            车里有三家店时他不知道该换地址还是该把某一家的货拿出来。
          -->
          <text v-if="outOfRangeNames.length" class="txt-caption recv__warn">
            {{ $t("confirm.outOfRange", { names: outOfRangeNames.join("、") }) }}
          </text>
          <!-- 两条出路（P6）：点整张卡是换地址；配送方式在购物车里选，回去换 -->
          <text v-if="outOfRangeNames.length" class="txt-caption sh-link recv__alt" @tap.stop="changeFulfillment">
            {{ $t("confirm.changeFulfillment") }}
          </text>
        </template>
        <!-- 没取到与「一条地址都没存过」是两件事：后者该去新建，前者该重试 -->
        <sh-empty v-else-if="addressFailed" line failed @retry="loadAddresses"></sh-empty>
        <view v-else class="recv__empty sh-row">
          <text class="txt-body recv__empty-text sh-row">{{ $t("confirm.pickAddress") }}</text>
          <text class="txt-caption recv__more">{{ $t("confirm.add") }}</text>
        </view>
        <!--
          **「当前位置」是上下文，不是收货地址** —— 要送到这儿就得留下姓名电话门牌，
          那是一条资料。所以这里只在**这一单真的要送**、而他又没有可用地址时问一次，
          点进去是带着坐标预填的新建地址页，不是替他偷偷存一条。
          （自提 / 到店核销那几条线走不到这个分支：不留地址也照样下单。）
        -->
        <text v-if="location.isTransient" class="txt-caption recv__here" @tap.stop="saveHereAsAddress">
          {{ $t("confirm.saveHere", { s: location.label }) }}
        </text>
      </view>

      <!-- 到店核销 / 即时发放 -->
      <view v-else class="recv">
        <text class="txt-strong">{{ $t(`fulfillmentDesc.${fulfillment}`) }}</text>
      </view>
    </view>

    <!--
      预约时段。**与地址并列而不是塞进地址块** —— 它们回答两个不同的问题：
      「去哪」和「几点」，缺任何一个这单都履约不了。
    -->
    <view v-if="needAppointment" class="sh-card block recv" @tap="openSlotPanel">
      <view class="sh-row sh-row--baseline">
        <text class="txt-strong">{{ $t("confirm.appointmentSlot") }}</text>
        <text v-if="!appointmentBlocked" class="txt-caption recv__more">{{ appointmentAt ? $t("confirm.change") : $t("confirm.pick") }}</text>
      </view>
      <text v-if="appointmentBlocked" class="txt-body recv__empty-text sh-row">{{ appointmentBlocked }}</text>
      <text v-else-if="appointmentText" class="txt-caption recv__sub sh-num">
        {{ $t("confirm.appointmentAt", { t: appointmentText }) }}
      </text>
      <text v-else class="txt-body recv__empty-text sh-row">{{ slotLost ? $t("confirm.failSlot") : $t("confirm.pickSlotHint") }}</text>
    </view>

    <!-- 商品 -->
    <view class="sh-card block">
      <!--
        **这一页才是拆单真正发生的地方**：提交后按商家生成 N 笔 ord_sub_order。
        此前这里只列一份平铺清单，用户看到「一单」、拿到两单。
      -->
      <template v-for="m in merchantSegments" :key="m.merchantNo">
        <view v-if="merchantSegments.length > 1" class="seg">
          <text class="txt-strong">{{ m.merchantName || $t("cart.unknownMerchant") }}</text>
        </view>
        <view
          v-if="needAddress && merchantSegments.length > 1"
          class="seg__recv"
          @tap="gotoAddressFor(m.merchantNo)"
        >
          <biz-address-card
            v-if="addressObjFor(m.merchantNo)"
            :address="addressObjFor(m.merchantNo)!"
            bare
            :more="String($t('confirm.change'))"
          ></biz-address-card>
          <text v-else class="txt-body recv__empty-text">{{ $t("confirm.pickAddress") }}</text>
        </view>

        <biz-sku-row
          v-for="it in m.items"
          :key="it.skuNo"
          :cover="it.cover"
          :title="it.title"
          :spec="it.spec"
          size="lg"
        >
          <view class="row__foot sh-row sh-row--between">
            <text class="txt-price sh-num">{{ money(it.price) }}</text>
            <!--
              **数量在这儿改，不用退回购物车**（原型 k02/k04）。
              用库里的 sh-stepper：夹取、点按面积、加减号的样子都在它那儿，
              自己写一只的话这三样都要再对一遍（闸门也会拦）。
              下界给 0：减到 0 = 把这一行移出本单（购物车里那行还在）。
            -->
            <sh-stepper
              :model-value="it.qty"
              :min="0"
              :max="maxQtyOf[it.skuNo] ?? Number.POSITIVE_INFINITY"
              @change="(n: number) => setQty(it, n)"
            ></sh-stepper>
          </view>
          <text v-if="atMax(it)" class="txt-caption sh-muted row__max">
            {{ maxText(it.skuNo) }}
          </text>
        </biz-sku-row>
      </template>

      <text v-if="merchantSegments.length > 1" class="txt-caption splitnote">
        {{ $t("confirm.splitNote", { n: merchantSegments.length }) }}
      </text>

      <!-- 赠品：单独列出来，让用户在付款前就看见 -->
      <view v-for="g in gifts" :key="`gift-${g.skuNo}`" class="sh-notice sh-notice--danger giftrow sh-row">
        <text class="txt-caption giftrow__tag">{{ $t("promo.gift") }}</text>
        <text class="txt-caption giftrow__text sh-num">
          {{ $t("promo.giftItem", { title: g.title, n: g.giftQty }) }}
        </text>
      </view>
    </view>

    <!-- 支付方式 + 积分 + 备注 -->
    <view class="sh-card block">
      <!--
        支付方式：只在走线下时写出来 —— 买家要知道这单是当面把钱给商家。
        线上（微信）是默认，底栏按钮已经说了「立即支付」，这里不再多一行。
        不给选择：小程序里线上与线下互斥（见 payMode 的注释）。
      -->
      <view v-if="payMode === PAY_MODE.OFFLINE" class="cell sh-row sh-row--between">
        <text class="txt-sub cell__k">{{ $t("confirm.payMode") }}</text>
        <text class="txt-sub txt-ink paymode">{{ $t("payMode.OFFLINE") }}</text>
      </view>
      <!-- 积分抵扣：上限是「券后金额」的固定比例，说清楚为什么抵不满 -->
      <view

        v-if="pointBalance > 0 || usePoints"

        class="cell sh-row sh-row--between"
        @tap="usePoints = !usePoints"
      >
        <text class="txt-sub cell__k">{{ $t("confirm.points") }}</text>
        <view class="pointsline sh-row">
          <!--
            ⚠️ **不可用时也要显示余额，并说明原因** —— 不能静默把入口藏起来。
            用户知道自己有 500 分，界面上却没有抵扣入口，他会当成 bug 来投诉，
            而客服看不出是哪一条策略关掉的。
          -->
          <text v-if="pointsBlockedReason" class="txt-bold txt-caption cell__v">
            {{ $t("confirm.pointsUnavailable") }}
          </text>
          <text v-else class="txt-bold txt-caption cell__v" :class="{ 'is-danger': usePoints && !!amount?.pointsUsed }">
            {{ usePoints && amount?.pointsUsed
              ? $t("confirm.pointsUsed", { n: amount.pointsUsed, p: money(amount.pointsDeductMinor) })
              : $t("confirm.pointsApplicable", { n: pointBalance }) }}
          </text>
          <sh-switch v-if="!pointsBlockedReason" :model-value="usePoints"></sh-switch>
        </view>
      </view>

      <view class="cell sh-row sh-row--between">
        <text class="txt-sub cell__k">{{ $t("confirm.remark") }}</text>
        <input maxlength="255" v-model="remark" class="txt-sub cell__input" :placeholder="$t('confirm.remarkPh')" />
      </view>
    </view>

    <!--
      金额为什么变了（P5 / P6）：活动刚结束、库存变少被压了数量。
      金额会自己变，**不说为什么变**的话他会以为页面算错了。
    -->
    <view v-if="endedNotice || clampNotice" class="txt-sub sh-notice sh-notice--warning cap">
      <text v-if="endedNotice">{{ endedNotice }}</text>
      <text v-if="clampNotice">{{ clampNotice }}</text>
    </view>

    <!-- 金额明细 -->
    <view v-if="amount" class="sh-card block">
      <view class="amt sh-row sh-row--between sh-row--top">
        <text class="txt-caption">{{ $t("confirm.goods") }}</text>
        <text class="txt-caption amt__v sh-num txt-ink">{{ money(amount.goodsMinor) }}</text>
      </view>
      <view class="amt sh-row sh-row--between sh-row--top">
        <text class="txt-caption">{{ $t("confirm.freight") }}</text>
        <text class="txt-caption amt__v sh-num txt-ink">
          {{ amount.freightMinor ? money(amount.freightMinor) : $t("confirm.free") }}
        </text>
      </view>
      <!--
        **活动 + 优惠券合并成一行「优惠」**（用户 2026-09-22：「活动在上、优惠券在下，
        优惠券里又包含活动」）。此前的三种毛病都在这一行修掉：
        ① 金额卡里活动逐条列 + 券一行 + 其它一行 —— 同一件事切成三段，用户 2026-09-21 已经吐过；
        ② 面板叫「优惠券」而第一段是活动 —— 想换活动的人不知道点哪儿；
        ③ 没可用券时那一行是灰的、点了没反应 —— 有券的人以为券丢了。
        现在只有一行「优惠」，右侧用一句话把「活动 -X · 券 -Y / N 张券可用」说完，
        点开是同一个面板（标题就叫「优惠」），面板里两段各带小标题。
      -->
      <view class="amt sh-row sh-row--between sh-row--top" @tap="pickCoupon">
        <text class="txt-caption">{{ $t("confirm.offer") }}</text>
        <text class="txt-caption amt__v cell__v" :class="offerSummary.tinted ? 'is-danger sh-num' : 'sh-muted'">
          {{ offerSummary.text }}
        </text>
      </view>
      <view v-if="pointsEnabled && amount.pointsDeductMinor" class="amt sh-row sh-row--between sh-row--top">
        <text class="txt-caption sh-num">{{ $t("confirm.pointsDeduct", { n: amount.pointsUsed }) }}</text>
        <text class="txt-caption amt__v sh-num is-danger">-{{ money(amount.pointsDeductMinor) }}</text>
      </view>
      <view v-if="pointsEnabled && amount.pointsEarn" class="amt sh-row sh-row--between sh-row--top">
        <text class="txt-caption">{{ $t("confirm.pointsEarn") }}</text>
        <text class="txt-caption amt__v amt__v--earn sh-num txt-ink txt-primary">+{{ amount.pointsEarn }}</text>
      </view>
      <!--
        服务端试算失败，上面这些数是**端上估算的**。
        端上不知道服务端有哪些活动，估出来的通常偏高一点点 ——
        不说这句的话，两个数长得一模一样，他会以为提交后被多扣了钱。
      -->
      <text v-if="amountStale" class="txt-caption amt__stale">{{ $t("confirm.estimateOnly") }}</text>
    </view>

    <!--
      **提交不了，要说是为什么。** 五个否决条件此前共用同一个灰按钮，
      屏幕上一个字都没有 —— 他看得见按钮点不动，却不知道该改哪儿。
      贴着提交条放：他往下滚就是为了按那个按钮，话要落在他视线的终点。
    -->
    <view v-if="submitBlockedReason" class="txt-caption sh-notice sh-notice--warning why">
      <text>{{ submitBlockedReason }}</text>
    </view>

    <sh-sheet :visible="slotPanel && !appointmentBlocked" :title="String($t('confirm.pickSlot'))" @close="slotPanel = false">
      <biz-appointment-picker v-if="typeof storeOffset === 'number'" :choices="choices" :offset="storeOffset"
        :selected="appointmentAt ? { at: appointmentAt, slotNo: appointmentSlotNo } : undefined" @pick="pickSlot"></biz-appointment-picker>
    </sh-sheet>

    <!--
      优惠面板（原型 k03）：**三段回答三个问题** ——
      活动是自动生效的、券要自己选、用不了的要说清为什么。
    -->
    <sh-sheet :visible="couponPanel" :title="String($t('confirm.couponPanel'))" @close="couponPanel = false">
      <!--
        **活动可以换、可以不参加**（优惠券全链路梳理 批 2）。同一家店只能参加一个；
        选了不参加，这家店的活动一个都不减 —— 常见的理由是参加满减后够不到券的门槛。
        后端没给选项时（老后端 / mock）回落到下面那段只读列表。
      -->
      <view v-if="offers?.merchants.length" class="sh-block">
        <text class="txt-caption txt-strong panel__head">{{ $t("confirm.panelActivityPick") }}</text>
        <view v-for="m in offers.merchants" :key="m.storeNo || m.merchantNo" class="sh-cells">
          <text v-if="offers.merchants.length > 1" class="txt-caption sh-muted">{{
            segmentName(m.storeNo || m.merchantNo, m.merchantName) }}</text>
          <view
            v-for="o in m.options"
            :key="o.activityNo"
            class="sh-cell sh-row sh-row--between"
            @tap="chooseActivity(m.storeNo || m.merchantNo, o.activityNo)"
          >
            <text class="txt-body sh-fill">{{ o.name }}</text>
            <text class="txt-body is-danger sh-num">-{{ money(o.amountMinor) }}</text>
            <sh-icon v-if="m.chosen === o.activityNo" name="check" :size="28" color="var(--sh-primary)"></sh-icon>
          </view>
          <view class="sh-cell sh-row sh-row--between" @tap="chooseActivity(m.storeNo || m.merchantNo, ACTIVITY_NONE)">
            <text class="txt-body">{{ $t("confirm.noActivity") }}</text>
            <sh-icon v-if="m.chosen === ACTIVITY_NONE" name="check" :size="28" color="var(--sh-primary)"></sh-icon>
          </view>
        </view>
      </view>
      <view v-else-if="autoActivities.length" class="sh-block">
        <text class="txt-caption txt-strong panel__head">{{ $t("confirm.panelActivityAuto") }}</text>
        <view v-for="(d, i) in autoActivities" :key="i" class="sh-cell sh-row sh-row--between">
          <text class="txt-body">{{ d.name }}</text>
          <text class="txt-body is-danger sh-num">-{{ money(d.amountMinor) }}</text>
        </view>
      </view>

      <view class="sh-block">
        <text class="txt-caption txt-strong panel__head">{{ $t("confirm.panelCoupon") }}</text>
      </view>
      <view class="sh-cells">
        <view class="sh-cell sh-row sh-row--between" @tap="chooseCoupon('')">
          <text class="txt-body">{{ $t("confirm.noCoupon") }}</text>
          <sh-icon v-if="!couponNo" name="check" :size="28" color="var(--sh-primary)"></sh-icon>
        </view>
        <view
          v-for="u in couponBest?.usable ?? []"
          :key="u.userCouponNo"
          class="sh-cell sh-row sh-row--between"
          @tap="chooseCoupon(u.userCouponNo)"
        >
          <view class="sh-fill cp__body">
            <text class="txt-body">{{ u.coupon.title }}</text>
            <text class="txt-caption sh-muted cp__meta">{{ couponMeta(u) }}</text>
          </view>
          <sh-icon
            v-if="couponNo === u.userCouponNo"
            name="check"
            :size="28"
            color="var(--sh-primary)"
          ></sh-icon>
        </view>
      </view>

      <!-- 用不了的**也要列出来**：券在他券包里，不列等于「券丢了」 -->
      <view v-if="couponBest?.unusable.length" class="sh-block">
        <text class="txt-caption sh-muted">
          {{ $t("confirm.couponUnusable", { n: couponBest.unusable.length }) }}
        </text>
        <view v-for="u in couponBest.unusable" :key="u.userCouponNo" class="sh-cell">
          <text class="txt-caption sh-muted">{{ unusableText(u) }}</text>
        </view>
      </view>

      <!--
        当前组合一共减多少；他自己选的组合不如系统算的最省组合时，说一句还能多省多少，给一个换回去的出口。
        不强制换：他可能就是想留着券下次用。
      -->
      <view v-if="amount" class="panel__sum sh-row sh-row--between">
        <text class="txt-body">{{ $t("confirm.panelSaved", { p: money(amount.discountMinor ?? 0) }) }}</text>
        <text v-if="missedSaving > 0" class="txt-caption sh-link" @tap="useSuggestion">
          {{ $t("confirm.useBest", { p: money(missedSaving) }) }}
        </text>
      </view>
    </sh-sheet>

    <view v-if="!user.isPhoneLogin" class="sh-block">
      <text class="sh-hint">{{ $t('phoneLogin.tip') }}</text>
      <biz-login-consent />
    </view>
    <sh-actionbar pill="lead" :pad="200">
      <view class="sh-fill">
        <text class="sh-muted">{{ amountPending ? $t("confirm.calculating") : $t("confirm.payable") }}</text>
        <text
          class="txt-price actionbar__total sh-num"
          :class="{ 'is-pending': amountPending }"
        >{{ money(amount?.payableMinor ?? 0) }}</text>
        <text v-if="amount?.discountMinor && !amountPending" class="txt-caption is-danger">
          {{ $t("confirm.savedTotal", { p: money(amount.discountMinor) }) }}
        </text>
      </view>
      <biz-phone-login-button class="actionbar__btn" size="md"
        :label="String(!user.isPhoneLogin ? $t('phoneGate.oneTap') : submitting ? $t('confirm.submitting')
          : payMode === PAY_MODE.ONLINE ? $t('confirm.payNow', { p: money(amount?.payableMinor ?? 0) }) : $t('confirm.submit'))"
        :disabled="user.isPhoneLogin ? !canSubmit : !items.length || submitting"
        :loading="submitting || revalidating"
        @authorize="loginContinuation = true" @ready="onSubmitReady"
        @cancel="loginContinuation = false" @error="loginContinuation = false" />
    </sh-actionbar>
    </template>

    <!--
      **必须留在 sh-scaffold 里面。** 这套 `--sh-*` 变量声明在 `:root, .sh-root` 上，
      而**小程序里没有 `:root`** —— 根节点叫 `page`，那条选择器一个节点都不匹配，
      全靠 scaffold 根节点上的 `.sh-root`。挂到 scaffold 外面就一个变量都继承不到：
      遮罩和卡片背景 `var(--sh-scrim)` / `var(--sh-surface)` 双双落空变透明，
      弹层文字直接浮在商品列表上，**看起来像页面串了行，而不像弹窗坏了**。
      H5 上不会露：浏览器里 `:root` 是匹配的。见 shared/tests/scaffold-scope.test.ts
    -->
    <!--
      绑完手机号**自动继续提交**，不让他再点一次「提交订单」——
      多那一次点击，人会以为刚才那下没生效。
    -->
    <!-- 所选地址上已有收货电话的话带进去：同一个号不让人输第二遍，只剩验证码 -->
  </sh-scaffold>
</template>

<style scoped>
.row__max {
  display: block;
  margin-top: 8rpx;
}
.recv {
  margin-top: 24rpx;
}

/* 「把当前位置存成地址」：低调一行，它是提议不是待办 —— 不留地址也照样能自提下单 */
.recv__here {
  display: block;
  margin-top: 8rpx;
  color: var(--sh-primary-text);
}
.recv__more {
  margin-inline-start: auto;
  color: var(--sh-primary-text);
}
.recv__sub {
  display: block;
  margin-top: 8rpx;
}
.recv__warn {
  display: block;
  margin-top: 8rpx;
  color: var(--sh-danger);
}
.recv__empty-text {
  flex: 1;
  color: var(--sh-sub);
}
.seg {
  display: flex;
  align-items: center;
  margin: 24rpx 0 8rpx;
}
.seg__recv {
  padding: 12rpx 0;
  border-bottom: 1rpx solid var(--sh-line);
}

.splitnote {
  display: block;
  margin-top: 16rpx;
}
.row__foot {
  margin-top: 16rpx;
}

.giftrow {
  gap: 12rpx;
  margin-top: 16rpx;
}
.giftrow__tag {
  color: var(--sh-danger);
  flex-shrink: 0;
}
.giftrow__text {
  color: var(--sh-danger);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cell {
  gap: 24rpx;
  padding: 20rpx 0;
}
.cell__k {
  color: var(--sh-ink);
  flex-shrink: 0;
}
.cell__v {
  text-align: end;
}
.cell__input {
  flex: 1;
  color: var(--sh-ink);
  text-align: end;
}
/* 面板里两段各带一个小标题：清晰的"活动 / 券"分界，别让用户以为整个面板叫「优惠券」 */
/* 小标题：字重走 .txt-strong，别自写 font-weight */
.panel__head {
  display: block;
  margin: 8rpx 0 12rpx;
}
.amt {
  padding: 12rpx 0;
}
.panel__sum {
  gap: 16rpx;
  padding-top: 24rpx;
}
.recv__alt {
  display: block;
  margin-top: 8rpx;
}


.actionbar__total {
  display: block;
}
.actionbar__btn {
  flex: 0 0 auto;
}


/* 提交不了的原因。用 warning 不用 danger：**它不是故障，是还差一步** */
.why {
  margin: 0 24rpx;
}

/* 试算在途：金额压暗而不是换成骨架 —— 上一次的数仍然是最好的猜测 */
.actionbar__total.is-pending {
  opacity: 0.45;
}
.amt__stale {
  display: block;
  padding-top: 12rpx;
  color: var(--sh-warning);
}

/* 能力提示：拦下的用醒目色，只是提醒的用弱一档 —— 两者的用户动作不同 */
/* 形态归 .sh-notice（拦下的用 danger、只是提醒的用 warning —— 两者要求的动作不同）；
   这里只留它相对页面边距的位置 */
.cap {
  margin: 16rpx 24rpx;
}
</style>
