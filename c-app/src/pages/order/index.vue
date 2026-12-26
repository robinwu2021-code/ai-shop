<script setup lang="ts">
import ShPointsEarning from "@ai-shop/ui/components/sh-points-earning.vue";
import type { OrderPointsEarning } from "@shared/types";
import { useRecipientName } from "@/shared/recipient-name";
const recipientName = useRecipientName();
// 订单详情：码 → 状态时间线 → 商品 → 金额 → 履约信息 → 操作。
// 码放最上面：待取货的用户打开订单，十有八九就是来看码的。
import { computed, onUnmounted, ref } from "vue";
import { codeLabelKey, orderView, showVerifyCode, statusTone } from "@shared/strategies/order-view";
import { useI18n } from "vue-i18n";
import { onHide, onShow, onLoad, onShareAppMessage, onPullDownRefresh } from "@dcloudio/uni-app";
import { buildShareMessage, canNativeShare } from "@shared/ports/share";
import { api } from "@/api";
import { CATEGORY_TYPE, ROUTES } from "@shared/utils/constants";
import { countdown } from "@ai-shop/core/datetime";
import { datetime, money } from "@shared/utils/format";
import type { GroupBuy, InvoiceRequest, Order, OrderStatus } from "@shared/types";
import { confirm, prompt } from "@ai-shop/ui/prompt";
import { appointmentTime } from "@/shared/appointment-time";
import { orderNoOf } from "@/shared/order-no";
import { openWxWaybillTracking } from "@/ports/wx-logistics";
import { expressOrderStatusKey } from "@ai-shop/core/trace-step";
import { refundProgressKey, canWithdrawAfterSale } from "@shared/strategies/order-phase1";
import { expressCompanyName as carrierNameOf } from "@shared/utils/express-companies";

const { t } = useI18n();
/**
 * 快递公司名（TDD-快递100商家寄件 §7 AC14）。订单一直带着 `expressCompany`（微信 delivery_id），
 * 只是没显示 —— 买家光看一串运单号，不知道该去哪家查。认不出的码原样显示，不吞掉。
 */
/** 有没有轨迹。没有就不渲染轨迹那一段 */
const hasTrace = computed(() => !!order.value?.trace?.nodes?.length);
const signedBeforeOrder = computed(() => order.value?.status === "FULFILLING"
  && order.value?.logisticsSync?.status === "DELIVERED"
  && !!order.value?.trace?.signedAt && !!order.value?.createdAt
  && order.value.trace.signedAt < order.value.createdAt);

/*
 * 状态文字：物流已有状态就显示物流步骤（微信可能只给状态、不给轨迹节点）；否则走**履约感知**的 orderView ——
 * FULFILLING + 快递 → 「已发货」，自提 → 「已到自提点」。
 * 只有在既无轨迹、又拿不到履约方式（跨商家支付视角，fulfillment 为空）时，才回落到原始状态词条。
 */
const statusLabel = computed(() => {
  const o = order.value;
  if (!o) return "";
  const projected = expressOrderStatusKey(o);
  if (projected) return String(t(projected));
  if (o.fulfillment) {
    const v = orderView(o.status, o.fulfillment, { appointmentAt: o.appointmentAt });
    return String(v.needsTime ? t(v.labelKey, { t: appointmentTime(o) }) : t(v.labelKey));
  }
  return String(t(`orderStatus.${o.status}`));
});
/**
 * 状态头的底色档（原型 c-order-detail）：待办给暖色、进行中给主色、终态给灰。
 * 与 statusTone（文字色，库件给）分开 —— 这里只决定 header 背景，不碰字色。
 */
const statusBg = computed(() => {
  const s = order.value?.status;
  if (s === "WAIT_PAY" || s === "WAIT_OFFLINE_PAY") return "head--warn";
  if (s === "COMPLETED" || s === "CANCELLED" || s === "REFUNDED") return "head--done";
  return "head--active";
});

/** 倒计时的「现在」。每次都取系统时间而不是自己减一秒，切后台回来自然是准的 */
const now = ref(Date.now());

/**
 * 待付款的剩余时间（状态头右上）。**只在还没过期时给** —— 过期了后端会把单关掉，
 * 这时再显示一个负数倒计时比不显示更糟。非待付款态恒空。
 */
const payLeft = computed(() => {
  const o = order.value;
  if (!o || o.status !== "WAIT_PAY" || !o.payDeadlineAt) return "";
  const left = o.payDeadlineAt - now.value;
  return left > 0 ? countdown(left) : "";
});

/** 有没有「货去哪」这件事要说：收货人 / 自提点 / 到货日 / 预约。都没有就不画那张卡 */
const hasDelivery = computed(() => {
  const o = order.value;
  if (!o) return false;
  return !!(o.receiver?.name || o.receiver?.address || o.pickupName || o.arriveDate || o.appointmentAt);
});

/** 商品卡的店头：门店名优先，没有门店（老数据/主体单）退回主体名 */
const shopName = computed(() => order.value?.store?.storeName || order.value?.merchantName || "");

/**
 * 吸底条的主操作：按「此刻最该做什么」排序 —— 去支付 > 评价 > 再来一单。
 *
 * <p><b>没有「申请售后」</b>：它有后续状态（审核中 / 已退款 / 被驳回），
 * 按本页的规矩归到会回读状态的卡片行。留在这里的话，运输中态会出现
 * **吸底条主位与售后卡各一颗「申请售后」** —— 这正是这次要去掉的那种重复。
 */
const primaryKey = computed<"pay" | "review" | "buyAgain">(() => {
  const o = order.value;
  if (o?.status === "WAIT_PAY" && !o.paymentResolution) return "pay";
  if (canReview.value) return "review";
  return "buyAgain";
});

/**
 * 吸底条的次要操作。**可以没有** —— 返回 null 时主操作占满宽。
 *
 * <p>此前它的类型是 `"cancel" | "afterSale" | "buyAgain"`，**兜底恒落「再来一单」**，
 * 而 `primaryKey` 的兜底也是它 —— 已完成且不可评价、不可售后时，
 * **吸底条两颗都叫「再来一单」**。加上页尾那排 `.ops` 又无条件给一颗，
 * 同一个动作在一屏里出现三次。现在反过来算：先定主操作，
 * 次要只在「确实还有第二件该做的事」时才有，且**必然与主操作不同名**。
 */
const secondaryOp = computed<"cancel" | "buyAgain" | null>(() => {
  // 取消：主操作里没有它（WAIT_PAY 的主操作是「去支付」），所以不会同名
  if (canCancel.value) return "cancel";
  /*
   * 次位固定给「再来一单」，**不给「申请售后」**。
   *
   * <p>售后是例外路径，钉在常驻条上等于每一单都在问「是不是有问题」；
   * 而且它有后续状态（审核中 / 已退款 / 被驳回），按本页的规矩
   * 「有后续状态的事做成会回读状态的卡片行」—— 它的入口在售后那张卡里。
   * 此前次位被售后占掉，结果是**「再来一单」在整页消失**：
   * 页尾那排删掉之后它没有别的落点，去重变成了砍功能。
   */
  if (primaryKey.value !== "buyAgain" && order.value?.status !== "WAIT_PAY") return "buyAgain";
  return null;
});

const primaryLabel = computed(() => {
  switch (primaryKey.value) {
    case "pay":
      return String(t("orders.pay"));
    case "review":
      return String(t("review.writeTitle"));
    default:
      return String(t("order.buyAgain"));
  }
});

function runPrimary() {
  switch (primaryKey.value) {
    case "pay":
      pay();
      break;
    case "review":
      review();
      break;
    default:
      buyAgain();
  }
}
/**
 * 这一单的明细由**微信插件**呈现吗。
 *
 * <p>是的话我们只给摘要（状态 + 最新一条 + 入口）：**明细在插件里已经有一份**，
 * 页面上再铺一遍是同一份数据说两次，而且两份的新旧还可能不一致。
 * 插件只在小程序里存在，所以 H5 / App 以及拿不到 token 的单仍然由我们自己铺 ——
 * 否则那些端什么都看不到。
 */
const traceInPlugin = computed(() =>
  order.value?.trace?.displayMode === "wx-plugin" && !!order.value?.trace?.displayToken);

/**
 * 「查看物流」这颗入口显不显示。**判据是「这一单有运单」，不是「插件可用」**。
 *
 * <p>此前写的是 `traceInPlugin` —— 微信物流插件可用时才给。插件确实通了
 * （生产两条运单都拿到了 token），但它的前提是 `surface=MP && profile=WX`：
 * **线下收款 / 余额支付的单，以及 H5 与 App，恒为假**，那几种情况一个入口都没有，
 * 轨迹只能靠卡下面恒铺开的那段时间线。
 */
const hasWaybill = computed(() => hasTrace.value || !!order.value?.expressNo);

/**
 * 自建轨迹展开着吗。**默认收起** —— 此前恒铺开，详情页被整条时间线顶得很长，
 * 而买家十次里九次只想知道「到哪了」，那一条在状态头已经有了。
 */
const traceOpen = ref(false);

/** 点「查看物流」：插件可用就交给微信那一屏，否则就地展开我们自己的轨迹 */
function openTrace() {
  if (traceInPlugin.value) {
    openWxTracking();
    return;
  }
  traceOpen.value = !traceOpen.value;
}
/** 摘要那一行。节点按时间倒序，第一条就是最新 */
const traceLatest = computed(() => order.value?.trace?.nodes?.[0]?.text ?? "");

const expressCompanyName = computed(() => {
  const code = order.value?.expressCompany;
  if (!code) return "";
  // 跨市场查名：台湾单的承运商码（TCAT 等）也要显示名称，不是原码
  return carrierNameOf(code) ?? code;
});

const order = ref<Order | null>(null);
const earningRows = ref<OrderPointsEarning[]>([]);
const earningFailed = ref(false);
let earningEpoch = 0;
async function loadEarning() {
  const no = order.value?.orderNo;
  const token = ++earningEpoch;
  earningRows.value = []; earningFailed.value = false;
  if (!no) return;
  try {
    const rows = await api.orderPointsEarning(no);
    if (token === earningEpoch && order.value?.orderNo === no) earningRows.value = rows;
  } catch { if (token === earningEpoch && order.value?.orderNo === no) earningFailed.value = true; }
}

/**
 * 这一单参加的团（原型 p08）。团单在订单里多一张进度卡：还差几人、还剩多久、邀请。
 * 此前订单详情看不出这是团单，用户只能回商品页去找那个团。取不到就不画，不拖垮订单页。
 */
const grp = ref<GroupBuy | null>(null);
const nativeShare = canNativeShare();
const grpOpen = computed(() => !!grp.value && grp.value.status === "OPEN" && grp.value.expireAt > now.value);
const orderNo = ref("");

/**
 * 「接下来会发生什么」。**按状态说**，没写过说明的状态返回空串（整行不显示）——
 * 编一句放之四海皆准的话，等于什么都没说。
 */
/** 已取消 / 已退款的单：券与积分去了哪。有一项说一项 */
const returnedLines = computed(() => {
  const r = order.value?.returned;
  if (!r) return [] as string[];
  const out: string[] = [];
  if (r.couponTitle) out.push(String(t("order.returned.coupon", { name: r.couponTitle })));
  if (r.pointsReturned) out.push(String(t("order.returned.points", { n: r.pointsReturned })));
  if (r.pointsClawedBack) out.push(String(t("order.returned.clawback", { n: r.pointsClawedBack })));
  return out;
});

const nextStepText = computed(() => {
  const o = order.value;
  if (!o) return "";
  const key = `order.next.${o.status}`;
  const text = String(t(key));
  // vue-i18n 找不到键时原样返回键名 —— 那正是「这个状态还没写过说明」
  return text === key ? "" : text;
});

/** 复制订单号。找客服要念这一串，照着屏幕抄最容易抄错 */
function copyOrderNo() {
  const no = order.value?.documentNo;
  if (!no) return;
  uni.setClipboardData({ data: no });
}
/** 运单号单独一颗复制：买家想去别处查就让他查，别堵着 */
function copyExpressNo() {
  const no = order.value?.expressNo;
  if (!no) return;
  uni.setClipboardData({ data: no });
}
/**
 * 打开微信官方物流页（TDD-物流轨迹多渠道 §2.6）。条件编译收在 ports/wx-logistics 里，
 * 这里只管「没打开成功就提示一句」。打不开的常因是插件没初始化好，不白跳。
 */
function openWxTracking() {
  const token = order.value?.trace?.displayToken;
  if (!token) return;
  // **先打开、再刷新**：打开发生在点击回调里，不能排在 await 后面（同 requestSubscribe 的手势问题）
  // 打不开就说一句：常因是插件没初始化好或版本老，不白跳
  if (!openWxWaybillTracking(token)) {
    uni.showToast({ title: String(t("trace.wxUnavailable")), icon: "none" });
  }
  refreshTrace();
}

/**
 * 问一次物流页端点（TDD-物流模块 批 3）：它会顺带向微信校正一次状态（10 分钟内不重复），
 * 回来的新状态 / 到柜提示盖到详情上 —— 买家从插件页返回时看到的是新的。拿不到就留着详情里的，不提示。
 */
async function refreshTrace() {
  try {
    const fresh = await api.orderTrace(orderNo.value);
    if (fresh && order.value) {
      order.value = { ...order.value, trace: { ...order.value.trace, ...fresh } };
    }
  } catch {
    /* 物流页是锦上添花：失败照用详情里的 */
  }
}
/**
 * 拉挂了。
 *
 * ⚠️ **此前整页挂在 `v-if="order"` 上**：拉不到就连 `sh-scaffold` 都不渲染 ——
 * 没有标题栏、没有皮肤根节点、没有一个字。那不是「加载中」的样子，
 * 是「这个 App 坏了」的样子，而用户唯一能做的是退出去再进来。
 */
const failed = ref(false);
/**
 * 后端说的那句话。**有就显示它，没有才回落到「多半是网络不通」** ——
 * 「订单不存在」这种情况下告诉用户去检查网络，是一句**错的**解释，
 * 而错的解释比没有解释更费时间。
 */
const failReason = ref("");

/*
 * 状态集合**标注成 `OrderStatus[]`**，不是裸的字符串数组。
 *
 * ⚠️ 这不是洁癖：下面 `canAfterSale` 原本写的是
 * `["PAID","ARRIVED","SHIPPED","COMPLETED"]`，而 `ARRIVED` / `SHIPPED`
 * 在状态模型重整时已经并成 `FULFILLING`（见 `OrderStatus` 的注释）——
 * **于是履约中的订单一直没有售后入口**，而那正是「货不对、货损了」
 * 最常被发现的时候。
 *
 * 类型系统当时抓不到：数组字面量被推断成 `string[]`，
 * 而 `Array<string>.includes()` 收任何字符串，两个「合法的字符串、
 * 非法的状态」编译器无话可说。标注之后再写错当场编译不过。
 */
const AFTER_SALE_STATES: readonly OrderStatus[] = ["PAID", "FULFILLING", "COMPLETED"];
/** 不能开票的状态。同样标注 —— 这里原本还排除着一个不存在的 `"CLOSED"` */
const NO_INVOICE_STATES: readonly OrderStatus[] = ["WAIT_PAY", "WAIT_OFFLINE_PAY", "CANCELLED"];

/**
 * 能不能取消。**判据对齐后端状态机**（`OrderStateMachine.ORDER`）：
 *   WAIT_PAY         → {PAID, CANCELLED, CLOSED}
 *   WAIT_OFFLINE_PAY → {PAID, CANCELLED}
 *   PAID             → {}          ← 空集
 *
 * ⚠️ 原本写的是 `WAIT_PAY || PAID`，**两个方向都错**：
 * 已付款的单会显示一个按钮、二次确认还承诺「库存将释放」，点下去必然报错；
 * 而当面付待收款（后端明确允许取消）反倒没有入口。
 *
 * 已付款要退钱走的是**售后**，不是取消 —— 也就是上面那条刚修好的路。
 */
const canCancel = computed(
  () => order.value?.status === "WAIT_PAY" || order.value?.status === "WAIT_OFFLINE_PAY" || batchCancellable.value,
);
/**
 * 社区集单（原型 s37）：**已付款**的集单单在截单前也能取消 —— 后端走全额退款，不是关单。
 * 截单时刻由后端给（`cancellableUntil`），过了它就不再给，端上只看「有没有」且没过点。
 */
const batchCancellable = computed(
  () => !!order.value?.cancellableUntil && order.value.cancellableUntil > now.value,
);
function batchTime(ms: number): string {
  const d = new Date(ms);
  return `${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")} `
    + `${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`;
}
/*
 * **支付视角（主单号打开、多店）不给售后入口**：售后是子单粒度，拿主单号提交必然「数据不存在」。
 * 单店的支付视角在 load() 里已切成订单视角，到这里的支付视角一定是多店 —— 各店卡片自己进。
 */
const canAfterSale = computed(
  () => !!order.value && !order.value.subOrders?.length && AFTER_SALE_STATES.includes(order.value.status),
);
/**
 * 能不能（再）发起售后：没申请过，或上一张已被驳回 / 已关闭（后端终态后允许再申请）。
 * **已退款暂不放开**：后端对已退款子单再申请时上限仍是全额实付、且会被支付侧幂等吞掉 ——
 * 等「部分退款记已退额」落地再开（TDD-订单售后三端断点修复 AC8）。
 */
const AFTER_SALE_REAPPLY: readonly string[] = ["REJECTED", "CLOSED"];
const canApplyAfterSale = computed(
  () => canAfterSale.value && (!order.value?.afterSale || AFTER_SALE_REAPPLY.includes(order.value.afterSale.status)),
);
const canReview = computed(
  () => order.value?.status === "COMPLETED" && !order.value?.reviewed,
);

/*
 * 开票（ADR-017 §3.4 条件 2）。**此前这里什么都没有** ——
 * C 端只有下单前一句「本商家无法开具发票」，连申请的地方都没有。
 * 而归集路径要成立，「平台开票给消费者」是四个必要条件之一：
 * 没有入口 = 没有履行途径。
 *
 * 开的是**平台的票**，不是商家的 —— 所以这个按钮跟商家有没有执照无关。
 */
const invoice = ref<InvoiceRequest | null>(null);
// 没成交就没有可开的票；被驳回过可以改抬头重申请
const canInvoice = computed(
  () =>
    !!order.value &&
    !NO_INVOICE_STATES.includes(order.value.status) &&
    (!invoice.value || invoice.value.status === "REJECTED"),
);

/** 发票按**主单**开：订单视角下 orderNo 是子单号，拿它去查/申请必然 NOT_FOUND */
const invoiceOrderNo = computed(() => order.value?.payOrderNo || orderNo.value);

async function loadInvoice() {
  if (!invoiceOrderNo.value) return;
  // 查不到是常态（这单还没申请过），后端返回 null 而不是报错
  invoice.value = await api.invoiceOfOrder(invoiceOrderNo.value);
}

async function applyInvoice() {
  /*
   * ⚠️ 原来这里是 `const { confirm, content } = await uni.showModal(...)` ——
   * **解构出的 `confirm` 会遮蔽同名的组合式**，同一个文件里另一处确认弹层
   * 一旦挪进这个函数就会静默拿到一个布尔值。换成 `prompt()` 顺带消掉这个隐患。
   *
   * `showModal` 的 `content` 在 `editable: true` 时是**输入框初值**不是说明文字 ——
   * 这一处用对了（填的是当前抬头），但那个二义在 B 端害过三次。
   * `prompt()` 把它拆成 `value`（初值）与 `hint`（说明）两个参数，坑长不出来。
   */
  const title = await prompt({
    title: String(t("invoice.applyTitle")),
    placeholder: String(t("invoice.titlePh")),
    value: invoice.value?.title ?? "",
  });
  if (!title?.trim()) return;
  const email = await prompt({
    title: String(t("invoice.emailTitle")),
    placeholder: String(t("invoice.emailPh")),
    value: invoice.value?.email ?? "",
  });
  if (!email?.trim()) return;
  try {
    // 这一版只收个人抬头：单位抬头要税号，而一个 showModal 收不了两个字段。
    // 收不全就开不出票 —— 与其半途报错，不如这一版先只做个人抬头，
    // 单位抬头等专门的表单页
    invoice.value = await api.applyInvoice({
      orderNo: invoiceOrderNo.value,
      titleType: "PERSONAL",
      title: title.trim(),
      email: email.trim(),
    });
    uni.showToast({ title: String(t("invoice.applied")), icon: "none" });
  } catch (e) {
    uni.showToast({ title: (e as Error).message, icon: "none" });
  }
}

/**
 * 电子发票开法（台湾，载具优先）：待付款与已付款的单都能选 ——
 * 付款前选的付款后按它开，已付款的若商家开了自动开立就当场开。按**主单号**提交，各子单各回结果。
 */
const CHOICE_STATES: readonly OrderStatus[] = ["WAIT_PAY", "WAIT_OFFLINE_PAY", "PAID", "FULFILLING", "COMPLETED"];
const canChooseInvoice = computed(() => !!order.value && CHOICE_STATES.includes(order.value.status));
function gotoInvoiceChoice() {
  uni.navigateTo({ url: `/pages/invoice-choice/index?orderNo=${encodeURIComponent(invoiceOrderNo.value)}` });
}

/** 那串码叫什么：自提码 / 核销码 / 兑换码。三端共用一份判据 */
const codeLabel = computed(() =>
  codeLabelKey(order.value?.items[0]?.type, order.value?.fulfillment),
);
// 快递/配送送到买家手上，没有核销这一步，不显示码（否则像冒出一个假取货码）
const showCode = computed(() =>
  showVerifyCode(order.value?.items[0]?.type, order.value?.fulfillment),
);

const isVirtualOrCard = computed(() => {
  const type = order.value?.items[0]?.type;
  return type === CATEGORY_TYPE.VIRTUAL || type === CATEGORY_TYPE.CARD;
});

async function load() {
  if (!orderNo.value) {
    /*
     * **没有单号时也要给出个交代**，不能直接 return。
     *
     * 此前 return 掉之后页面上只剩一个标题栏 —— 一整片白，没有任何文字、
     * 没有重试、也没有出路。而微信《小程序订单管理》的规范里写明
     * 「页面不出现加载失败等 bug」，这种空白正是会被驳回的形态。
     *
     * 走 failed 这条既有的空态：它已经有「没能加载出来 + 重试」的样子，
     * 不必为这一种情形再造一个新界面。
     */
    failed.value = true;
    failReason.value = String(t("order.noOrderNo"));
    return;
  }
  failed.value = false;
  failReason.value = "";
  try {
    let o = await api.orderDetail(orderNo.value, paymentReference.value);
    orderNo.value = o.orderNo;
    paymentReference.value = false;
    /*
     * **主单号打开、只有一家店 → 切到那张订单的视角**。收银台「查看订单」、微信购物订单都用主单号跳进来；
     * 支付视角不挂售后、码与轨迹，售后入口拿主单号提交必然「数据不存在」。单店时两个视角是同一笔单，
     * 直接换成订单视角，后续售后/评价/轨迹都按子单号走。多店留在支付视角（各店卡片自己进）。
     */
    const only = o.subOrders?.length === 1 ? (o.subOrders[0]?.orderNo ?? "") : "";
    if (only && only !== o.orderNo) {
      orderNo.value = only;
      o = await api.orderDetail(only);
    }
    order.value = o;
    void loadEarning();
    // 开票按主单号查，要等详情回来才知道主单号
    await loadInvoice();
    grp.value = o.groupNo ? await api.groupBuyDetail(o.groupNo).catch(() => null) : null;
  } catch (e) {
    // 留着上一次的 `order`：从售后页返回时重拉失败，把已经看到的详情
    // 清成空白只会更糟
    failed.value = true;
    failReason.value = (e as Error).message || "";
  }
}

function openGroup() {
  if (grp.value) uni.navigateTo({ url: `${ROUTES.group}?groupNo=${grp.value.groupNo}` });
}

// 团单页上的「邀请邻居来拼」分享的是团页，不是订单（订单只有本人看得了）
onShareAppMessage(() => {
  const g = grp.value;
  return buildShareMessage({
    title: g ? String(t("group.shareNeed", { n: g.need, title: g.title })) : "",
    path: g ? `${ROUTES.group}?groupNo=${g.groupNo}` : ROUTES.home,
  });
});

async function cancel() {
  const o = order.value;
  if (!o) return;
  const ok = await confirm({
    title: String(t("pay.cancelTitle")),
    hint: String(batchCancellable.value ? t("order.batchCancelTip") : t("pay.cancelTip")),
  });
  if (!ok) return;
  try {
    order.value = await api.cancelOrder(o.orderNo);
  } catch (e) {
    uni.showToast({ title: (e as Error).message, icon: "none" });
  }
}

function pay() {
  if (order.value?.paymentResolution) return;
  uni.navigateTo({ url: `${ROUTES.pay}?orderNo=${orderNo.value}` });
}

const canReceive = computed(() => order.value?.status === "FULFILLING"
  && order.value.fulfillment === "EXPRESS" && !order.value.subOrders?.length);
const receiptBusy = ref(false);
async function receive() {
  const o = order.value;
  if (!o || !canReceive.value || receiptBusy.value) return;
  if (!await confirm({ title: String(t("order.confirmReceipt")), hint: String(t("order.receiptHint")) })) return;
  receiptBusy.value = true;
  try { await api.confirmReceipt(o.orderNo); await load(); }
  catch (e) { uni.showToast({ title: (e as Error).message, icon: "none" }); }
  finally { receiptBusy.value = false; }
}
const withdrawing = ref(false);
async function withdrawAfterSale() {
  const sale = order.value?.afterSale;
  if (!sale || !canWithdrawAfterSale(sale) || withdrawing.value) return;
  if (!await confirm({ title: String(t("afterSale.withdraw")) })) return;
  withdrawing.value = true;
  try { await api.cancelAfterSale(sale.afterSaleNo); await load(); }
  catch (e) { uni.showToast({ title: (e as Error).message, icon: "none" }); }
  finally { withdrawing.value = false; }
}

function afterSale() {
  uni.navigateTo({ url: `${ROUTES.afterSale}?orderNo=${orderNo.value}` });
}

function review() {
  const first = order.value?.items.find((it) => !it.isGift);
  uni.navigateTo({
    url: `${ROUTES.reviewWrite}?orderNo=${orderNo.value}&goodsNo=${first?.goodsNo ?? ""}`,
  });
}

/**
 * 售后进行中的两个后续动作（C-FF 售后闭环后半段）。
 * 放在订单页而不是售后页：用户回头找的是「我那个订单」，不是「那次申请」。
 */
async function fillExpress() {
  const o = order.value;
  if (!o) return;
  const no = (await prompt({
    title: String(t("afterSale.returnExpressTitle")),
    placeholder: String(t("afterSale.returnExpressPh")),
  }))?.trim();
  if (!no) return;
  try {
    // 返回的是售后单，不是订单 —— 赋给 order 会把整个详情页覆盖成一张售后单。
    // 售后单变了就重新拉一次订单，让时间线与状态一起对上
    await api.fillReturnExpress(o.afterSale!.afterSaleNo, no);
    await load();
    uni.showToast({ title: String(t("afterSale.returnExpressOk")), icon: "none" });
  } catch (e) {
    uni.showToast({ title: (e as Error).message, icon: "none" });
  }
}

async function dispute() {
  const o = order.value;
  if (!o) return;
  const reason = (await prompt({
    title: String(t("afterSale.disputeTitle")),
    placeholder: String(t("afterSale.disputePh")),
  }))?.trim();
  if (!reason) return;
  try {
    await api.raiseDispute(o.afterSale!.afterSaleNo, reason);
    await load();
    uni.showToast({ title: String(t("afterSale.disputeOk")), icon: "none" });
  } catch (e) {
    uni.showToast({ title: (e as Error).message, icon: "none" });
  }
}

function buyAgain() {
  const first = order.value?.items.find((it) => !it.isGift);
  if (first) uni.navigateTo({ url: `${ROUTES.goods}?goodsNo=${first.goodsNo}` });
}

// New external payment links use ?paymentReference=<channel reference>.
// Unknown legacy orderNo links are resolved exactly by the backend before payment fallback.
const paymentReference = ref(false);
onLoad((q) => {
  const payment = (q?.paymentReference as string) || "";
  paymentReference.value = Boolean(payment);
  orderNo.value = orderNoOf(payment || (q?.orderNo as string) || "");
});

let timer: ReturnType<typeof setInterval> | undefined;
/** 到点后下一次该去问后端的时刻。0 = 还没到点 */
let nextCheckAt = 0;
let checksLeft = 0;
/** 关单任务每分钟整点跑一次：隔 10 秒问一次、问 8 次，盖得住一整轮 */
const MAX_CHECKS = 8;

/**
 * 每秒走一下；付款或拼团到点了就重拉订单。
 *
 * 关单是后端定时任务做的，会比到点晚一会儿 —— 只拉一次的话，页面会停在「待付款」、
 * 倒计时没了、「去支付」还在。所以没变就隔 10 秒再问，问够次数为止。
 */
function tick() {
  now.value = Date.now();
  const o = order.value;
  const g = grp.value;
  const due = (o?.status === "WAIT_PAY" && !!o.payDeadlineAt && o.payDeadlineAt <= now.value)
    || (g?.status === "OPEN" && g.expireAt <= now.value);
  if (!due) {
    nextCheckAt = 0;
    checksLeft = MAX_CHECKS;
    return;
  }
  if (checksLeft <= 0 || now.value < nextCheckAt) return;
  checksLeft--;
  nextCheckAt = now.value + 10_000;
  void load();
}
function stopTick() {
  clearInterval(timer);
  timer = undefined;
}

// 用 onShow 而非 onLoad 加载：从售后页返回时状态会变，必须重新拉
onShow(() => {
  stopTick();
  now.value = Date.now();
  // onShow 自己会拉一次；已经过点的单从 10 秒后再接着问
  checksLeft = MAX_CHECKS;
  nextCheckAt = now.value + 10_000;
  timer = setInterval(tick, 1000);
  return load();
});
onHide(stopTick);
onUnmounted(stopTick);

// 下拉刷新：页面一直开着时，商家发了货等状态变化也能主动拉到最新
onPullDownRefresh(async () => {
  await load();
  uni.stopPullDownRefresh();
});
</script>

<template>
  <sh-scaffold title-key="order.title">
    <!--
      **外壳常在**：拉不到也要有标题栏与皮肤根节点。
      此前整页挂在 `v-if="order"` 上，失败时是一整片白。
    -->
    <sh-empty
      v-if="!order && failed"
      :text="String($t('common.loadFailed'))"
      :tip="String(failReason || $t('common.loadFailedTip'))"
    >
      <template #action>
        <view class="sh-btn sh-btn--sm" @tap="load">{{ $t("common.retry") }}</view>
      </template>
    </sh-empty>

    <template v-if="order">
      <ShPointsEarning :rows="earningRows" :failed="earningFailed" @retry="loadEarning" />
    <!--
      订单详情重排（原型 prototypes/c-order-detail.html，2026-10-10）。
      恒定骨架：状态头 → 收货/自提 → 店铺+商品 → 金额 → 订单信息 → 附属卡 → 吸底操作条。
      「货到哪、我该做什么」提到最顶，对账要念的（单号/时间）沉到下面。
    -->

    <!-- ① 状态头：满宽大字 + 按状态底色；已发货把物流并进来（原型 s01–s04） -->
    <view class="sh-card block ostat" :class="statusBg">
      <view class="ostat__head">
        <view class="sh-row sh-row--between ostat__line">
          <text class="ostat__st" :class="statusTone(order.status)">
            {{ statusLabel }}
          </text>
          <!-- 右上：待付款给倒计时；只要有运单就给物流入口（插件 or 就地展开） -->
          <text v-if="payLeft" class="txt-caption ostat__cd sh-num">{{ payLeft }}</text>
          <sh-go
            v-else-if="hasWaybill"
            :text="String(traceOpen && !traceInPlugin ? $t('trace.fold') : $t('trace.openWx'))"
            @tap="openTrace"
          ></sh-go>
        </view>
        <!-- 有物流就说最新那条（比状态词具体）；没有就说「接下来会发生什么」 -->
        <text v-if="hasTrace" class="txt-caption ostat__sub">{{ traceLatest }}</text>
        <text v-if="order.status === 'FULFILLING' && order.logisticsSync?.status === 'DELIVERED'"
          class="txt-caption ostat__sub">
          {{ $t(signedBeforeOrder ? "order.signedBeforeOrder" : "order.signedPendingReviewHint") }}
        </text>
        <text v-if="order.logisticsSync?.pending" class="txt-caption ostat__sub">
          {{ $t("order.syncPending") }}{{ order.logisticsSync.reason ? ` · ${order.logisticsSync.reason}` : "" }}
        </text>
        <text v-else-if="nextStepText && !(order.status === 'FULFILLING' && order.logisticsSync?.status === 'DELIVERED')"
          class="txt-caption ostat__sub">{{ nextStepText }}</text>
        <!-- 承运商 + 单号：已发货才有，点一下复制 -->
        <text v-if="order.expressNo" class="txt-caption ostat__sub sh-num" @tap="copyExpressNo">
          {{ expressCompanyName ? `${expressCompanyName} ${order.expressNo}` : order.expressNo }}
          <text class="txt-primary">{{ $t("order.copy") }}</text>
        </text>
      </view>
      <!-- 退了什么说什么（P3）：只在后端真查到时出现 -->
      <view v-if="returnedLines.length" class="ostat__body returned">
        <text v-for="(l, i) in returnedLines" :key="i" class="txt-caption txt-primary">{{ l }}</text>
      </view>
      <!--
        轨迹明细只在插件不可用时铺（走微信插件的单，明细在插件那一屏；两边新旧还可能不一致），
        且**要点开才铺**（见 traceOpen）—— 恒铺开会把详情页顶得很长。
        不画地图：城市级示意回答不了「今天到不到」。
      -->
      <view v-if="hasTrace && !traceInPlugin && traceOpen" class="ostat__body">
        <sh-trace :trace="order.trace!" :show-map="false" @open-wx="openWxTracking"></sh-trace>
      </view>
    </view>

    <view v-if="batchCancellable" class="sh-notice sh-notice--warning">
      <text class="txt-caption">{{ $t("order.batchCancelBefore", { t: batchTime(order.cancellableUntil!) }) }}</text>
    </view>

    <!-- ② 收货 / 自提：紧跟状态。快递给收货人，自提给取件点与码 —— 一张卡回答「货去哪」 -->
    <view v-if="hasDelivery" class="sh-card block recvcard">
      <view class="sh-row sh-row--between">
        <text class="txt-caption sh-muted">{{ $t("track.receiverTitle") }}</text>
        <text v-if="order.fulfillment" class="txt-caption sh-chip tiny">
          {{ $t(`fulfillment.${order.fulfillment}`) }}
        </text>
      </view>
      <view v-if="order.receiver && (order.receiver.name || order.receiver.phone)" class="sh-row sh-row--between recv">
        <text class="txt-strong">{{ recipientName(order.receiver.name, order.receiver.salutation) }}</text>
        <text v-if="order.receiver.phone" class="txt-caption sh-muted sh-num">{{ order.receiver.phone }}</text>
      </view>
      <text v-if="order.receiver?.address" class="txt-caption sh-muted">{{ order.receiver.address }}</text>
      <!-- 自提：取件点 / 到货日 / 预约时刻 -->
      <text v-if="order.pickupName" class="txt-strong">{{ order.pickupName }}</text>
      <text v-if="order.arriveDate" class="txt-caption sh-muted sh-num">
        {{ $t("order.batchPickup") }} {{ order.arriveDate }}
      </text>
      <text v-if="order.appointmentAt" class="txt-caption sh-muted sh-num">
        {{ $t("order.appointment") }} {{ appointmentTime(order) }}
      </text>
    </view>

    <!--
      码：待取货的用户主要就是来看这个，所以紧跟取件信息。
      **一张卡，标签按品类变** —— 自提码 / 核销码 / 兑换码后端合在同一个字段。
    -->
    <view v-if="order.verifyCode && order.status !== 'COMPLETED' && showCode" class="sh-card codecard">
      <text class="txt-caption codecard__label">{{ $t(codeLabel) }}</text>
      <text class="txt-hero codecard__v sh-num">{{ order.verifyCode }}</text>
      <text class="txt-caption codecard__hint">
        {{ isVirtualOrCard ? $t("order.redeemHint") : $t("order.codeHint") }}
      </text>
    </view>

    <!-- 拼团进度（原型 p08）：团单才有。整张卡进团页 -->
    <view v-if="grp" class="sh-card block grpcard" @tap="openGroup">
      <view class="sh-row sh-row--between">
        <text class="txt-strong">
          {{ grpOpen ? $t("order.groupNeed", { n: grp.need }) : $t(`group.status.${grp.status}`) }}
        </text>
        <text class="txt-caption sh-num">{{ grp.joinedCount }} / {{ grp.minCount }}</text>
      </view>
      <text v-if="grpOpen" class="txt-caption txt-quiet sh-num">
        {{ $t("order.groupLeft", { t: countdown(grp.expireAt - now) }) }}
      </text>
      <button v-if="grpOpen && nativeShare" class="sh-btn sh-btn--sm grpcard__invite" open-type="share" @tap.stop>
        {{ $t("group.invite") }}
      </button>
    </view>

    <!-- ③ 店铺 + 商品：商品上面给店名，买家才知道这单是谁发的（原型 s01–s04 的店头） -->
    <view class="sh-card block">
      <text v-if="shopName" class="txt-strong shop">{{ shopName }}</text>
      <biz-sku-row
        v-for="(it, i) in order.items"
        :key="i"
        :cover="it.cover"
        :title="it.title"
        :spec="it.spec"
      >
        <template #right>
          <view class="row__right">
            <text v-if="it.isGift" class="txt-caption sh-chip sh-chip--danger tiny">
              {{ $t("promo.gift") }}
            </text>
            <text v-else class="txt-strong row__price sh-num">{{ money(it.price) }}</text>
            <text class="txt-caption row__qty sh-num">×{{ it.qty }}</text>
          </view>
        </template>
      </biz-sku-row>
    </view>

    <!-- ④ 金额 -->
    <view class="sh-card block">
      <view class="amt sh-row sh-row--between sh-row--top">
        <text class="txt-caption">{{ $t("confirm.goods") }}</text>
        <text class="txt-caption amt__v sh-num txt-ink">{{ money(order.amount.goodsMinor) }}</text>
      </view>
      <view class="amt sh-row sh-row--between sh-row--top">
        <text class="txt-caption">{{ $t("confirm.freight") }}</text>
        <text class="txt-caption amt__v sh-num txt-ink">
          {{ order.amount.freightMinor ? money(order.amount.freightMinor) : $t("confirm.free") }}
        </text>
      </view>
      <view v-if="order.amount.discountMinor" class="amt sh-row sh-row--between sh-row--top">
        <text class="txt-caption">{{ $t("confirm.discount") }}</text>
        <text class="txt-caption amt__v sh-num is-danger">-{{ money(order.amount.discountMinor) }}</text>
      </view>
      <!-- 原订单冻结的优惠及本店分摊 -->
      <view
        v-for="(d, k) in order.discountLines ?? []"
        :key="k"
        class="amt sh-row sh-row--between sh-row--top"
      >
        <text class="txt-caption sh-muted">
          {{ d.kind === "COUPON" && !d.name ? $t("confirm.couponDiscount") : $t(d.kind === "COUPON" ? "confirm.fromCoupon" : "confirm.fromActivity", { name: d.name }) }}
        </text>
        <text class="txt-caption amt__v sh-num sh-muted">-{{ money(d.amountMinor) }}</text>
      </view>
      <view v-if="order.amount.weighAdjustMinor" class="amt sh-row sh-row--between sh-row--top">
        <text class="txt-caption">{{ $t("order.weighAdjust") }}</text>
        <text class="txt-caption amt__v sh-num txt-ink">{{ money(order.amount.weighAdjustMinor) }}</text>
      </view>
      <view class="amt amt--total sh-row sh-row--between sh-row--top">
        <text class="txt-caption">{{ $t("order.paid") }}</text>
        <text class="txt-price sh-num">
          {{ money(order.amount.paidMinor || order.amount.payableMinor) }}
        </text>
      </view>
    </view>

    <!--
      ⑤ 订单信息独立成卡（原型）：单号 + 各节点时刻。
      此前它并在金额卡尾部，而找客服念单号与核对金额是两件事；时间线原来是一列带圆点的长表，
      占掉大半屏——这里压成每节点一行，信息不丢、版面短一半。
    -->
    <view class="sh-card block">
      <view v-if="order.documentNo" class="fact sh-row sh-row--between sh-row--top">
        <text class="txt-caption fact__k">{{ $t("order.orderNo") }}</text>
        <!-- 找客服时他要念这一串：给一颗复制，别让人照着屏幕抄 -->
        <text class="txt-caption fact__v sh-num" @tap="copyOrderNo">
          {{ order.documentNo }} <text class="txt-primary">{{ $t("order.copy") }}</text>
        </text>
      </view>
      <view class="fact sh-row sh-row--between sh-row--top">
        <text class="txt-caption fact__k">{{ $t("order.createdAt") }}</text>
        <text class="txt-caption fact__v sh-num">{{ datetime(order.createdAt) }}</text>
      </view>
      <view
        v-for="(n, i) in order.timeline"
        :key="i"
        class="fact sh-row sh-row--between sh-row--top"
      >
        <text class="txt-caption fact__k sh-muted">{{ n.label }}</text>
        <text class="txt-caption fact__v sh-num sh-muted">{{ datetime(n.at) }}</text>
      </view>
    </view>

    <!-- 商家披露：分账场景下必须让用户知道钱付给了谁（ADR-002 §5）。
         购物车跨商家会拆成多笔子订单，一单只对应一家 —— 不说清楚，
         用户看到账单上出现陌生商户名会直接当成盗刷。 -->
    <view v-if="order.merchantName" class="sh-card block">
      <text class="txt-sub disclose">{{ $t("order.providedBy", { m: order.merchantName }) }}</text>
      <text v-if="(order.payGroupSize ?? 1) > 1" class="sh-muted disclose__hint">
        {{ $t("order.splitHint") }}
      </text>
    </view>

    <!--
      还没申请过售后：入口做成一行，**与发票卡同构**。
      它不上吸底条 —— 售后是例外路径，钉在常驻条上等于每单都在问「是不是有问题」；
      而且它有后续状态，申请之后这一行就被下面那张进行中的卡取代。
    -->
    <text v-if="order.paymentResolution" class="txt-caption">{{ $t("pay.manualRequired") }}</text>
    <view v-if="canReceive" class="sh-card"><text class="sh-btn" @tap="receive">{{ $t("order.confirmReceipt") }}</text></view>
    <view v-if="canApplyAfterSale" class="sh-card as" @tap="afterSale">
      <view class="sh-row sh-row--between">
        <text class="sh-muted">{{ $t("afterSale.section") }}</text>
        <text class="txt-caption txt-primary">{{ $t("order.afterSale") }}</text>
      </view>
    </view>

    <!-- 售后进行中：把「下一步该我做什么」直接摆出来，别让用户自己找入口。
         判据是**售后单存在**，不是订单状态 —— 订单在售后期间保持原状态。 -->
    <view v-if="order.afterSale" class="sh-card as">
      <text class="txt-body as__title">
        {{ $t(`afterSale.status.${order.afterSale.status}`) }}
      </text>
      <text v-if="canWithdrawAfterSale(order.afterSale)" class="sh-link" @tap="withdrawAfterSale">{{ $t("afterSale.withdraw") }}</text>
      <text v-if="order.afterSale.merchantReply" class="as__reply">
        {{ $t("afterSale.merchantReply") }}{{ order.afterSale.merchantReply }}
      </text>
      <text class="txt-caption as__hint">{{ $t(refundProgressKey(order.afterSale)) }}</text>
      <view
        v-if="order.afterSale.status === 'WAIT_RETURN'"
        class="sh-btn as__btn"
        @tap="fillExpress"
      >
        {{ $t("afterSale.fillExpress") }}
      </view>
      <view
        v-else-if="order.afterSale.canEscalate ?? order.afterSale.status === 'REJECTED'"
        class="sh-btn sh-btn--soft as__btn"
        @tap="dispute"
      >
        {{ $t("afterSale.raiseDispute") }}
      </view>
    </view>

    <!--
      开票：**一张会回读状态的卡，不是页尾一颗按钮**。
      申请完就没下文是这类入口最常见的失败，所以申请入口与状态结果在同一张卡里 ——
      点这张卡去申请，申请完它原地变成「已申请 / 已开 / 被驳回」。
      顺带把它从页尾那排按钮里拿掉：那排整个删了（操作只在吸底条一处）。
    -->
    <view v-if="invoice || canInvoice" class="sh-card invoicecard" @tap="canInvoice && applyInvoice()">
      <view class="sh-row sh-row--between">
        <text class="sh-muted">{{ $t("invoice.section") }}</text>
        <text v-if="canInvoice" class="txt-caption txt-primary">
          {{ invoice ? $t("invoice.reapply") : $t("invoice.apply") }}
        </text>
      </view>
      <template v-if="invoice">
        <text class="invoicecard__st">{{ $t(`invoiceStatus.${invoice.status}`) }}</text>
        <text v-if="invoice.status === 'ISSUED'" class="sh-muted">
          {{ $t("invoice.sentTo", { email: invoice.email }) }}
        </text>
        <text v-if="invoice.rejectReason" class="sh-muted">{{ invoice.rejectReason }}</text>
      </template>
    </view>

    <view v-if="canChooseInvoice" class="sh-card invoicecard sh-row sh-row--between" @tap="gotoInvoiceChoice">
      <text class="sh-muted">{{ $t("salesInvoice.orderEntry") }}</text>
      <text class="txt-caption txt-primary">{{ $t("salesInvoice.orderEntryHint") }} ›</text>
    </view>

    <!--
      ⑥ 吸底操作条：收编进库件 <sh-actionbar>（C 端统一的贴底形态，已收 12 处）。
      **此前这里手搓 <view class="bar"> fixed 条，在小程序端底色变透明** ——
      --sh-* 变量声明在 .sh-root 上（小程序没有 :root），手搓的条拿不到 `--sh-surface`，
      药丸底与按钮底一起透掉，和其他吸底页不一致（2026-10-10 店主反馈）。
      组件自带定位 + 底色 + 占位块（占位高它自己算，不再手估）。
      lead 档：左实付、右主次按钮（与 cart / order-confirm 同款）。
    -->
    <sh-actionbar pill="lead">
      <view class="sh-fill">
        <text class="txt-caption sh-muted">{{ $t("order.paid") }}</text>
        <text class="txt-price sh-num obar__price">
          {{ money(order.amount.paidMinor || order.amount.payableMinor) }}
        </text>
      </view>
      <view v-if="secondaryOp === 'cancel'" class="txt-body sh-btn sh-btn--muted obar__btn" @tap="cancel">
        {{ $t("order.cancel") }}
      </view>
      <view v-else-if="secondaryOp === 'buyAgain'" class="txt-body sh-btn sh-btn--muted obar__btn" @tap="buyAgain">
        {{ $t("order.buyAgain") }}
      </view>
      <view class="txt-body sh-btn obar__btn" @tap="runPrimary">{{ primaryLabel }}</view>
    </sh-actionbar>
    </template>

  </sh-scaffold>
</template>

<style scoped>
.recv { margin-top: 8rpx; }
.returned {
  display: flex;
  flex-direction: column;
  gap: 4rpx;
  margin-top: 12rpx;
}
/* 拼团进度卡（p08）：三行竖排，邀请按钮贴左 */
.grpcard {
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}
.grpcard__invite {
  align-self: flex-start;
  margin: 8rpx 0 0;
}

.as__title {
  display: block;
}
.as__reply,
.as__hint {
  display: block;
  margin-top: 8rpx;
}
.as__btn {
  margin-top: 24rpx;
}

.disclose {
  display: block;
  color: var(--sh-ink);
}
.disclose__hint {
  display: block;
  margin-top: 8rpx;
}

.codecard {
  text-align: center;
  background: var(--sh-primary-tint);
}
.codecard--redeem {
  background: var(--sh-warning-tint);
  margin-top: 20rpx;
}
.codecard__label {
  display: block;
  color: var(--sh-primary-text);
}
.codecard--redeem .codecard__label {
  color: var(--sh-warning);
}
.codecard__v {
  display: block;
  letter-spacing: 8rpx;
  margin-top: 16rpx;
}
.codecard__hint {
  display: block;
  margin-top: 16rpx;
}
/* 状态头（原型 c-order-detail）：**满宽**大字 + 按状态档的底色，像京东/淘宝那张醒目的头。
   卡自己 padding 归零，头与身各自留白，底色才能铺满整张卡宽。
   只给背景与字号，字色仍交给 statusTone 库件（见上面那条注释的理由）。 */
.ostat {
  padding: 0;
  overflow: hidden;
}
.ostat__head {
  padding: 28rpx 24rpx 24rpx;
}
.ostat.head--warn .ostat__head {
  background: var(--sh-warning-tint);
}
.ostat.head--active .ostat__head {
  background: var(--sh-primary-tint);
}
.ostat.head--done .ostat__head {
  background: var(--sh-faint);
}
.ostat__line {
  align-items: baseline;
}
.ostat__st {
  font-size: 40rpx;
  font-weight: 600;
  line-height: 1.25;
}
.ostat__cd {
  flex-shrink: 0;
}
.ostat__sub {
  display: block;
  margin-top: 12rpx;
}
.ostat__body {
  padding: 20rpx 24rpx;
}

/* 收货 / 自提：一张卡回答「货去哪」 */
.recvcard {
  gap: 8rpx;
}

/* 商品卡的店头 */
.shop {
  display: block;
  margin-bottom: 12rpx;
}

/* 吸底按钮：库件 sh-btn 默认块级满宽，放进 <sh-actionbar> 的横向药丸里要按内容宽。
   padding-inline 对齐 order-confirm 的 actionbar__btn（52rpx），各页一个样 */
.obar__btn {
  flex: 0 0 auto;
  padding-inline: 52rpx;
}
.obar__price {
  line-height: 1.2;
}
.row__right {
  text-align: end;
  flex-shrink: 0;
}
.tiny {
  padding: 4rpx 16rpx;
}
.row__price {
  display: block;
}
.row__qty {
  display: block;
  margin-top: 4rpx;
}
.amt {
  padding: 12rpx 0;
}
.amt--total {
  margin-top: 12rpx;
}


.fact {
  gap: 32rpx;
  padding: 12rpx 0;
}
.fact__k {
  flex-shrink: 0;
}
.fact__v {
  color: var(--sh-ink);
  text-align: end;
}
</style>
