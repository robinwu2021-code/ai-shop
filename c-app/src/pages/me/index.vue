<script setup lang="ts">
import type { MyFission } from "@shared/types";
import type { BuyerPointsAccount } from "@/api/contract";
// 我的：登录入口 + 归属信息 + 外观与语言。
// 列表项之间用间距分块，不用分隔线（扁平色块风格）。
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { onShow } from "@dcloudio/uni-app";
import { openWxCustomerService } from "@shared/ports";
import { requestSubscribe, SUBSCRIBE_TMPL } from "@shared/ports/push";
import { api } from "@/api";
import { useUserStore } from "@/stores/user";
import { useConfigStore } from "@/stores/config";
// 小程序才有原生客服会话；借 canNativeShare 判端（两者的条件编译判据相同）
import { canNativeShare } from "@shared/ports/share";
import BizLoginPanel from "@/components/biz/biz-login-panel.vue";
import { useCommunityStore } from "@/stores/community";
import { useLocationStore } from "@/stores/location";
import { FEATURES, ROUTES } from "@shared/utils/constants";
import { confirm } from "@ai-shop/ui/prompt";

const { t } = useI18n();

/** 构建版本号（vite define 注入）。见「帮助中心」那一行上方的注释 */
const buildVersion = __BUILD_VERSION__;
const user = useUserStore();
const config = useConfigStore();
/** 「我的」页的绑定入口。静默登录之后「有账号没手机号」是常态 */
const phoneGate = ref(false);
const community = useCommunityStore();
const location = useLocationStore();
const themeVisible = ref(false);
const pointAccounts = ref<BuyerPointsAccount[]>([]);
const pointsFailed = ref(false);
const pointsHint = computed(() => {
  if (pointsFailed.value) return String(t("points.nameLoadFailed"));
  const first = pointAccounts.value[0];
  if (pointAccounts.value.length === 1 && first)
    return `${first.name} · ${t("points.entryHint", { n: first.balance })}`;
  return pointAccounts.value.length > 1
    ? String(t("points.typeCount", { n: pointAccounts.value.length }))
    : String(t("points.viewLedger"));
});
const unread = ref(0);

function gotoLogin() {
  // 统一闸：这里要的其实是手机号（账号 openid 打开小程序就静默拿到了）
  if (user.isPhoneLogin) gotoProfile();
}
/**
 * 商家运营入口。**只在「并进了 B 端分包」的那种构建里出现**
 * （`VITE_WITH_BIZ`，由 scripts/with-biz.mjs 注入）；普通 c-app 包里这张卡不存在，
 * 跳转目标 `/pkg-biz/_entry/index` 也不在包里。
 *
 * <p>端上不再判断「他是不是商家」：会员与商家是两套账号，从会员这边看不出来。
 * 点进去走商家端自己的登录。
 */
const withBiz = import.meta.env.VITE_WITH_BIZ === "1";

function gotoBizOps() {
  /*
   * **进商家端这一下，顺带把商家那三条通知的订阅授权要了**（TDD-微信订阅消息优先 AC8）。
   *
   * 为什么挂在这里而不是只挂在发货/核销那些动作上：商家进来第一件事多半是看单，
   * 而「来单提醒」恰恰要在**他还没做任何操作时**就能响。只挂在业务动作上的话，
   * 他不发货就永远没有额度 —— 2026-10-09 真机实测正是如此：
   * 支付成功、站内信与 App 推送都到了，微信一条没发，因为 notify_subscribe 里一行都没有。
   *
   * **必须在 navigateTo 之前同步调起**：微信只认用户点击当下的授权框，
   * 页面一跳就弹不出来（同结算页那条）。不等它：授权框与跳转各走各的。
   *
   * 额度按 C 端 user_no 记。**商家账号已与会员分开**（TDD-商家端独立登录与员工帐号），
   * 发给商家登录人时按 user_no 查不到这份额度 —— 商家微信通知要等「商家绑 openid」那件事做了才通。
   */
  void requestSubscribe([
    SUBSCRIBE_TMPL.mchNewOrder, SUBSCRIBE_TMPL.mchAfterSale, SUBSCRIBE_TMPL.mchReview,
  ]).then((r) => {
    if (r.accepted.length) void api.subscribeReport(r.accepted, true);
    if (r.rejected.length) void api.subscribeReport(r.rejected, false);
  });
  uni.navigateTo({ url: "/pkg-biz/_entry/index" });
}
/**
 * 退出登录。二次确认是必要的 —— 这一格紧挨着「帮助」，误触代价是重新走一遍登录。
 * 真正作废服务端会话在 store 里做（见 stores/user.ts 的说明）。
 */
async function onLogout() {
  // 用 callback 包 Promise，与本文件其他确认弹窗一致 —— uni 的 showModal
  // 在各端上并非都返回 Promise，直接 await 在小程序里拿不到 confirm
  const ok = await confirm({ title: String(t("me.logout")), hint: String(t("me.logoutConfirm")) });
  if (!ok) return;
  await user.logout();
  uni.reLaunch({ url: "/pages/home/index" });
}

/**
 * 注销账号。**微信对有账号体系的小程序要求提供这个入口**（上架审核会查）。
 *
 * <p>与「退出登录」隔开一段距离并用弱化的样式：两者一字之差、后果天差地别 ——
 * 退出登录再登回来就是；注销之后同一个微信进来是**一个全新账号**，
 * 旧账号的订单、卡券、积分他都再也看不到。
 *
 * <p>确认框把后果逐条说出来，而不是「确定要注销吗？」——
 * 那句话没有给他任何判断依据。
 */
async function onDeregister() {
  const ok = await confirm({ title: String(t("me.deregister")), hint: String(t("me.deregisterConfirm")), confirmText: String(t("me.deregisterYes")), danger: true });
  if (!ok) return;
  try {
    await api.deregister();
    await user.logout();
    uni.showToast({ title: String(t("me.deregisterDone")), icon: "none" });
    setTimeout(() => uni.reLaunch({ url: "/pages/home/index" }), 1200);
  } catch (e) {
    /*
     * 有未完成订单时后端回 70028。**要把他送到订单列表去** ——
     * 只说「还有未完成的订单」而不给入口，他得自己翻。
     */
    if ((e as { code?: number }).code === 70028) {
      void confirm({
        title: String(t("me.deregisterBlocked")),
        hint: String(t("me.deregisterBlockedTip")),
        confirmText: String(t("me.viewOrders")),
      }).then((ok) => {
        if (ok) uni.switchTab({ url: "/pages/order/index" });
      });
      return;
    }
    uni.showToast({ title: (e as Error).message, icon: "none" });
  }
}

/** 位置就是地址 —— 选社区自提点那一页已经删了（买家不再挑点） */
function gotoProfile() {
  uni.navigateTo({ url: ROUTES.profile });
}

/** 头像是个能喂给 <image> 的地址吗。存量里还有 emoji 与空值 */
function isImageUrl(v?: string): boolean {
  return !!v && (v.startsWith("http") || v.startsWith("/"));
}

/**
 * 头部显示的名字。
 *
 * <p>还没设过昵称时显示的是「去设置昵称」而不是那个占位名 ——
 * 占位名看起来就是个真名字，那正是以前没人改昵称的原因（线上 23/23 都是它）。
 */
const displayName = computed(() =>
  user.user?.nicknameSet ? user.user?.nickname : String(t("profile.nicknameCta")),
);

function gotoCommunity() {
  uni.navigateTo({ url: ROUTES.address });
}

function gotoStoredValue() { uni.navigateTo({ url: ROUTES.storedValue }); }
/** 我的发票（台湾电子发票：各商家开给我的，存载具的就在这里看） */
function gotoSalesInvoices() { uni.navigateTo({ url: "/pages/sales-invoices/index" }); }

function gotoPoints() {
  uni.navigateTo({ url: ROUTES.points });
}

function gotoMessages() {
  uni.navigateTo({ url: ROUTES.messages });
}

function gotoMemberships() {
  uni.navigateTo({ url: ROUTES.myMemberships });
}

function gotoCoupons() {
  uni.navigateTo({ url: ROUTES.coupons });
}

/**
 * 邀请有礼（§3.1）。**取不到就当没有活动** —— 这一条是锦上添花，
 * 不能因为它把「我的」整页点亮成失败态（领券条同一条取舍）。
 */
const fission = ref<MyFission | null>(null);

/**
 * 小程序上才有原生客服会话（`open-type="contact"`）。
 * 其余端显示邮箱 —— 画一颗点了没反应的按钮比没有按钮更糟。
 */
const nativeContact = canNativeShare();

/**
 * 配齐了就走**微信客服**（企业微信那款），否则退回小程序原生客服会话。
 * 判据是 store 的 `wxKfReady`：`corpId` 与 `url` **两个都要有** ——
 * 半截参数调过去失败是静默的，界面上与「压根没配」一模一样。
 */
const wxKf = computed(() => nativeContact && config.wxKfReady);

/**
 * 打开微信客服。**整段必须同步** —— 这个 API 在 iOS 上要求由用户手势直接触发，
 * 中间插一次 await（比如现拉配置）就会被判「并非点击触发」而失败；
 * Android 却能过，于是那样写的代码只在 iOS 真机上才现形。
 * 配置是冷启动就拿到的，所以这里点开即用。
 */
function openWxKf() {
  openWxCustomerService(config.customerService, () => {
    uni.showToast({ title: String(t("me.contactFailed")), icon: "none" });
  });
}
/** 平台邮箱。与官网页脚同一个地址，改了两处都要改（官网在 site.config.ts） */
const PLATFORM_EMAIL = "hello@hxmall.top";

function gotoInvite() {
  uni.navigateTo({ url: ROUTES.invite });
}

function gotoCards() {
  uni.navigateTo({ url: ROUTES.cards });
}

function gotoOrders() {
  uni.navigateTo({ url: ROUTES.orders });
}

function gotoAddress() {
  uni.navigateTo({ url: ROUTES.address });
}

function gotoFavorites() {
  uni.navigateTo({ url: ROUTES.favorites });
}

function gotoMyGroups() {
  uni.navigateTo({ url: ROUTES.myGroups });
}

function gotoGroups() {
  uni.navigateTo({ url: ROUTES.groups });
}

function gotoVisited() {
  uni.switchTab({ url: ROUTES.merchants });
}

function refreshMe() {
  const token = user.token;
  if (user.isPhoneLogin) {
    user.loadProfile();
    // 只取一个数 —— 拉整个列表数未读是把带宽当角标用
    api.unreadMessages().then((n) => { if (user.token === token) unread.value = n; }).catch(() => {});
    // 没有在跑的活动时后端返回 null，那条入口就整条不显示
    api.myFission().then((f) => { if (user.token === token) fission.value = f; }).catch(() => { if (user.token === token) fission.value = null; });
  } else {
    /*
     * **未登录必须清零**：这一条此前写在 isLogin 块外面 ——
     * 于是未登录的人也会看到「N 条未读」，而那不是他的消息；
     * 接真后端时还会白挨一个 401（并可能触发全局登出跳转）。
     * 不清零的话，登出之后旧数字还挂在那儿。
     */
    unread.value = 0;
    // 登出之后不该还挂着别人的邀请进度
    fission.value = null;
  }
  if (config.flag("points") && user.isPhoneLogin) {
    api.pointsAccounts().then((accounts) => { if (user.token === token) { pointAccounts.value = accounts; pointsFailed.value = false; } })
      .catch(() => { if (user.token === token) { pointAccounts.value = []; pointsFailed.value = true; } });
  } else { pointAccounts.value = []; pointsFailed.value = false; }
}
onShow(refreshMe);
watch(() => user.isPhoneLogin ? user.token : "", () => {
  unread.value = 0; fission.value = null; pointAccounts.value = []; pointsFailed.value = false;
  refreshMe();
});
</script>

<template>
  <sh-scaffold title-key="tab.me" tab="me">
    <!--
      登录后点这张卡进个人资料页（C-AC-08）。
      **此前登录后整张卡点了没反应** —— 而每个人的名字都是建户时给的占位名
      （线上 23/23），也就是说这个平台上没有任何人改过昵称：不是没人想改，是没有入口。
    -->
    <biz-login-panel v-if="!user.isPhoneLogin" />
    <view v-if="user.isPhoneLogin" class="sh-card head sh-row" @tap="user.isPhoneLogin ? gotoProfile() : gotoLogin()">
      <!--
        头像可能是 URL、emoji 或空。三种都要显示得出来 ——
        把一个 emoji 喂给 <image> 的结果是一个碎图标，而不是一张头像。
      -->
      <image
        v-if="isImageUrl(user.user?.avatar)"
        class="head__avatar head__avatar--img"
        :src="user.user?.avatar"
        mode="aspectFill"
      />
      <text v-else class="head__avatar">{{ user.user?.avatar || "🙂" }}</text>
      <view class="sh-fill">
        <text class="txt-title head__name">
          {{ user.isPhoneLogin ? displayName : $t("me.login") }}
        </text>
        <!--
          静默登录之后**有账号但没手机号**是常态，此时旧写法显示的是一片空白 ——
          用户不知道那一行为什么空着，更不知道能点。
          现在空着的时候直接说「去绑定」，它就是入口。
        -->
        <text v-if="!user.isPhoneLogin" class="txt-caption head__sub">{{ $t("me.loginHint") }}</text>
        <text v-else-if="user.user?.phone" class="txt-caption head__sub">{{ user.user.phone }}</text>
        <text v-else class="txt-caption head__sub head__sub--action txt-primary" @tap.stop="phoneGate = true">
          {{ $t("me.bindPhone") }}
        </text>
      </view>
    </view>

    <view class="sh-cells">
      <!--
        「我的位置」：显示的是**位置**，不是自提点。
        自提点已经改成下单时按地址匹配（TDD-C端位置选择-地址取代自提点），
        这一行再显示某个点就是在说一件已经不存在的事。

        原来它下面还有一行「我的常去店」，取的是绑定自提点的承接商家 ——
        没有绑定自提点之后它恒为「—」。**一行永远是「—」比没有这一行更糟**：
        每次进来都要看一眼，每次都没有内容。删掉。
      -->
      <view class="sh-cell sh-row sh-row--between" @tap="gotoCommunity">
        <text class="txt-body cell__label">{{ $t("me.myPlace") }}</text>
        <text class="txt-caption cell__value">{{ location.label || $t("me.unset") }}</text>
      </view>
    </view>

    <!-- 交易：订单、券、地址 —— 买东西相关的都在这一组 -->
    <view class="sh-cells">
      <view class="sh-cell sh-row sh-row--between" @tap="gotoMessages">
        <text class="txt-body cell__label">{{ $t("message.title") }}</text>
        <!--
          未登录时**什么都不显示**。显示「已全部阅读」是在说一句假话：
          它暗示这个人有消息且都读过了，而他还没登录，平台根本不知道他是谁。
          与上面「我的常去店」未登录时显示「—」是同一个口径。
        -->
        <text v-if="user.isPhoneLogin" class="txt-caption cell__value sh-num">
          {{ unread ? $t("message.unread", { n: unread }) : $t("message.allRead") }}
        </text>
      </view>
      <view class="sh-cell sh-row sh-row--between" @tap="gotoOrders">
        <text class="txt-body cell__label">{{ $t("orders.title") }}</text>
      </view>
      <!-- 我的收藏（原型 g08）：商品与店铺两栏 -->
      <view class="sh-cell sh-row sh-row--between" @tap="gotoFavorites">
        <text class="txt-body cell__label">{{ $t("favorites.title") }}</text>
      </view>
      <view class="sh-cell sh-row sh-row--between" @tap="gotoCoupons">
        <text class="txt-body cell__label">{{ $t("coupon.title") }}</text>
      </view>
      <view class="sh-cell sh-row sh-row--between" @tap="gotoSalesInvoices">
        <text class="txt-body cell__label">{{ $t("salesInvoice.title") }}</text>
      </view>
      <!--
        邀请有礼（§3.1）。**没有在跑的活动时整条不出现** ——
        一个点进去说「暂无活动」的入口比没有入口更糟。
        右侧显示的是「已邀请 N 人」而不是活动名：他来这一屏是想知道自己的进度。
      -->
      <view v-if="fission" class="sh-cell sh-row sh-row--between" @tap="gotoInvite">
        <text class="txt-body cell__label">{{ $t("invite.title") }}</text>
        <text class="txt-caption cell__value sh-num">
          {{ $t("invite.entryHint", { n: fission.myInvited }) }}
        </text>
      </view>
      <!-- 会员与消息：**退订入口必须在显眼处**，藏起来的开关等于没有 -->
      <view class="sh-cell sh-row sh-row--between" @tap="gotoMemberships">
        <text class="txt-body cell__label">{{ $t("myMembership.title") }}</text>
      </view>
      <view v-if="FEATURES.cards" class="sh-cell sh-row sh-row--between" @tap="gotoCards">
        <text class="txt-body cell__label">{{ $t("cards.title") }}</text>
      </view>
      <view class="sh-cell sh-row sh-row--between" @tap="gotoAddress">
        <text class="txt-body cell__label">{{ $t("address.title") }}</text>
      </view>
      <view class="sh-cell sh-row sh-row--between" @tap="gotoStoredValue">
        <text class="txt-body cell__label">{{ $t("storedValue.title") }}</text>
        <text class="txt-caption cell__value">{{ $t("storedValue.entryHint") }}</text>
      </view>
      <view v-if="config.flag('points')" class="sh-cell sh-row sh-row--between" @tap="pointsFailed ? refreshMe() : gotoPoints()">
        <text class="txt-body cell__label">{{ $t("points.title") }}</text>
        <text class="txt-caption cell__value sh-num">{{ pointsHint }}</text>
      </view>
    </view>

    <!-- 邻里：团、买过的店 —— 与「人」相关的一组 -->
    <view class="sh-cells">
      <!-- 我的拼团（p12）。「我发起的团」（邻里自提的签收核销）收进那一页的页底 -->
      <view class="sh-cell sh-row sh-row--between" @tap="gotoMyGroups">
        <text class="txt-body cell__label">{{ $t("myGroups.title") }}</text>
      </view>
      <view class="sh-cell sh-row sh-row--between" @tap="gotoGroups">
        <text class="txt-body cell__label">{{ $t("groups.title") }}</text>
      </view>
      <view class="sh-cell sh-row sh-row--between" @tap="gotoVisited">
        <text class="txt-body cell__label">{{ $t("visited.title") }}</text>
      </view>
    </view>

    <!--
      商家运营：**只在并进 B 端分包的构建里出现**（见 gotoBizOps 说明）。
      店主在手机上随手看单 / 核销 / 上下架 / 售后；建品、盘点、报表等重活在商家版 App 里。
    -->
    <view v-if="withBiz" class="sh-card sh-row sh-row--between open-shop" @tap="gotoBizOps">
      <text class="txt-title txt-primary">{{ $t("merchant.bizOps") }}</text>
      <text class="txt-caption txt-primary">›</text>
    </view>

    <!-- 设置：与生意无关，放最后 -->
    <view class="sh-cells">
      <!--
        联系客服（TDD-C 端裂变与商家招募 §4.1）。

        <p>**优先走微信客服**（企业微信那款，`wx.openCustomerServiceChat`）——
        会话落在企业微信里，能分配、有存档。参数由冷启动的 bootstrap 下发，
        没配齐就退回小程序原生的客服会话（`open-type="contact"`）。
        这也是这一屏在小程序里唯一能做的对外联络 ——
        招商、入驻、商家申请那一类按类目红线不能出现（自营类目的包里有它会被判平台型经营
        而驳回），而「联系客服」是任何小程序都该有的。

        <p>⚠️ 它要在微信后台**配过客服人员**才有反应，否则点了什么都不发生。
        H5/App 上没有这个能力，那两端显示平台邮箱。
      -->
      <view class="sh-cell sh-row sh-row--between contact">
        <text class="txt-body cell__label">{{ $t("me.contact") }}</text>
        <!-- 小程序上原生客服按钮自己会说话，不再加一句解释；H5 上显示邮箱 —— 那是信息不是解释 -->
        <text v-if="!nativeContact" class="txt-caption cell__value">{{ PLATFORM_EMAIL }}</text>
        <!-- 配齐了走微信客服（会话落在企业微信里）；没配齐退回小程序原生客服会话 -->
        <view v-else-if="wxKf" class="contact__btn" @tap="openWxKf"></view>
        <button v-else class="contact__btn" open-type="contact"></button>
      </view>
      <view class="sh-cell sh-row sh-row--between" @tap="themeVisible = true">
        <text class="txt-body cell__label">{{ $t("me.appearance") }}</text>
      </view>
      <!--
        帮助中心这一行带**构建版本号**。它不是给用户看的功能说明，
        是为了回答一个联调时反复出现的问题：**我手上这份是不是刚传的那一版**。
        没有它的时候，「改了没生效」与「装的是旧包」在屏幕上长得一模一样，
        而两者的排查方向完全相反。
        版本串形如 `0.1.1 · 0904-1955`，后半段是构建时刻 —— 见 vite.config.mts。
      -->
      <view class="sh-cell sh-row sh-row--between">
        <text class="txt-body cell__label">{{ $t("me.help") }}</text>
      </view>
      <view class="sh-cell sh-row sh-row--between">
        <text class="txt-body cell__label">{{ $t("me.version") }}</text>
        <text class="txt-caption cell__value">{{ buildVersion }}</text>
      </view>
      <!-- 此前**整个 c-app 没有退出登录入口** —— store 里的 logout() 是死代码。
           没有入口意味着共用设备上无法结束会话，而令牌在服务端一直有效 -->
      <view v-if="user.isPhoneLogin" class="sh-cell sh-row sh-row--between" @tap="onLogout">
        <text class="txt-body cell__label">{{ $t("me.logout") }}</text>
      </view>
    </view>

    <!--
      注销单独一块、离「退出登录」远一点。两者一字之差、后果天差地别：
      退出登录再登回来就是；注销之后同一个微信进来是一个全新账号。
      微信要求有这个入口（上架审核会查），但不该让它看起来像个常用操作。
    -->
    <view v-if="user.isPhoneLogin" class="danger" @tap="onDeregister">
      <text class="txt-sub">{{ $t("me.deregister") }}</text>
    </view>

    <sh-theme-sheet :visible="themeVisible" @close="themeVisible = false"></sh-theme-sheet>

    <!--
      **必须留在 sh-scaffold 里面。** 这套 `--sh-*` 变量声明在 `:root, .sh-root` 上，
      而**小程序里没有 `:root`** —— 根节点叫 `page`，那条选择器一个节点都不匹配，
      全靠 scaffold 根节点上的 `.sh-root`。挂到 scaffold 外面就一个变量都继承不到：
      遮罩和卡片背景 `var(--sh-scrim)` / `var(--sh-surface)` 双双落空变透明，
      弹层文字直接浮在商品列表上，**看起来像页面串了行，而不像弹窗坏了**。
      H5 上不会露：浏览器里 `:root` 是匹配的。见 shared/tests/scaffold-scope.test.ts
    -->
</sh-scaffold>
</template>

<style scoped>

.head {
  gap: 28rpx;
}
.head__avatar {
  width: 104rpx;
  height: 104rpx;
  border-radius: 9999px;
  background: var(--sh-faint);
  text-align: center;
  line-height: 104rpx;
  font-size: 52rpx;
  flex-shrink: 0;
}

/*
 * 真头像那一支：盖掉上面那三条给文字用的属性。
 * 不盖的话 line-height 会把图往下推，而 <image> 的默认尺寸会盖过 width/height。
 */
.head__avatar--img {
  line-height: 0;
  font-size: 0;
  background: transparent;
}

.head__name {
  display: block;
}
.head__sub {
  display: block;
  margin-top: 8rpx;
}
.danger {
  margin: 48rpx 0 24rpx;
  padding: 24rpx;
  text-align: center;
}

/* 开店入口：单独一块、主色标题 —— 它此前混在「我买过什么」那一串里，想开店的人看不见。
   标题与右侧状态的颜色走库件 .txt-primary（base.css 里它晚于 .txt-title / .txt-caption
   定义，所以盖得住它们的 color），页面这边只留底色 */
.open-shop {
  background: var(--sh-primary-tint);
}
.cell__label {
  flex-shrink: 0;
}
.cell__value {
  text-align: end;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 客服：原生按钮盖在整行上，自己不占视觉 */
.contact {
  position: relative;
}
.contact__btn {
  position: absolute;
  inset: 0;
  padding: 0;
  margin: 0;
  background: transparent;
  border: none;
  opacity: 0;
}
</style>
