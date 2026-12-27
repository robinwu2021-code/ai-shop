// 端能力：触达。小程序=订阅消息（一次性授权，必须在关键节点收集）；
// App 推送通过原生 SDK 获取个推 cid，见 ADR-018。

/**
 * 小程序订阅消息模板 id。
 *
 * <p>默认值与后端桩（StubWxSubscribeGateway）的记账键一致 —— 桩世界里前端收集、
 * 后端扣减用同一套假模板号，链路闭环可测。上线前两端各配真实模板号：
 * 这里走 VITE_WX_TPL_*，后端走 shop.wx.templates.*，**两边必须是同一个 id**，
 * 否则前端攒的额度后端查不到，一条都发不出。
 */
export const SUBSCRIBE_TMPL = {
  arrived: (import.meta.env?.VITE_WX_TPL_ARRIVED as string) || "STUB_TPL_ORDER_ARRIVED",
  refunded: (import.meta.env?.VITE_WX_TPL_REFUNDED as string) || "STUB_TPL_REFUNDED",
  /**
   * 新品开售提醒。**在收藏店铺那一刻收集** —— 一次授权只够一条，
   * 所以它是「一次预约」而不是「订阅关系」：发完就没了，用户要再点一次收藏。
   */
  newGoods: (import.meta.env?.VITE_WX_TPL_NEW_GOODS as string) || "STUB_TPL_NEW_GOODS",
  /**
   * 快递三个节点（揽收 / 派件 / 签收），**只给线下付款的快递单收**（TDD-物流模块 批 4）：
   * 微信支付单的物流动态微信自己推。三个模板三份额度 —— 一次授权只够一条，
   * 共用一个模板的话揽收那条就把额度用完了。没配的节点被下面的过滤器剔掉，不弹。
   */
  waybillPickedUp: (import.meta.env?.VITE_WX_TPL_WAYBILL_PICKED_UP as string) || "STUB_TPL_WAYBILL_PICKED_UP",
  waybillDelivering: (import.meta.env?.VITE_WX_TPL_WAYBILL_DELIVERING as string) || "STUB_TPL_WAYBILL_DELIVERING",
  waybillSigned: (import.meta.env?.VITE_WX_TPL_WAYBILL_SIGNED as string) || "STUB_TPL_WAYBILL_SIGNED",
  /*
   * 以下七个见 TDD-微信订阅消息优先：买家四个，商家三个。
   * 商家三个也从 c-app 的 .env 取 —— 商家页面在小程序里是 c-app 构建的分包（with-biz.mjs），
   * App 构建调不起订阅消息，这三个在那里取不到值也无所谓。
   */
  afterSaleResult: (import.meta.env?.VITE_WX_TPL_AFTER_SALE_RESULT as string) || "STUB_TPL_AFTER_SALE_RESULT",
  returnWait: (import.meta.env?.VITE_WX_TPL_RETURN_WAIT as string) || "STUB_TPL_RETURN_WAIT",
  groupResult: (import.meta.env?.VITE_WX_TPL_GROUP_RESULT as string) || "STUB_TPL_GROUP_RESULT",
  deliveryStart: (import.meta.env?.VITE_WX_TPL_DELIVERY_START as string) || "STUB_TPL_DELIVERY_START",
  mchNewOrder: (import.meta.env?.VITE_WX_TPL_MCH_NEW_ORDER as string) || "STUB_TPL_MCH_NEW_ORDER",
  mchAfterSale: (import.meta.env?.VITE_WX_TPL_MCH_AFTER_SALE as string) || "STUB_TPL_MCH_AFTER_SALE",
  mchReview: (import.meta.env?.VITE_WX_TPL_MCH_REVIEW as string) || "STUB_TPL_MCH_REVIEW",
} as const;

/**
 * 一张单在「下单 / 支付」那一下该问哪几个模板（TDD-微信订阅消息优先 §2.2）。
 *
 * <p>微信一次最多问 3 个，**顺序即优先级**：拼团结果排第一（没成团 = 钱要退，比物流节点要紧）。
 * 微信支付的快递单一个都不问 —— 它的发货与物流动态微信自己推，再发就是重复打扰。
 *
 * @param offline true = 线下付款（结算页提交时问）；false = 微信支付单（支付回调时问）
 */
export function orderSubscribeTmpls(
  fulfillment: string | undefined,
  opts: { offline: boolean; grouped: boolean },
): string[] {
  const out: string[] = [];
  if (opts.grouped) out.push(SUBSCRIBE_TMPL.groupResult);
  if (fulfillment === "EXPRESS") {
    if (opts.offline) {
      out.push(SUBSCRIBE_TMPL.waybillPickedUp, SUBSCRIBE_TMPL.waybillDelivering, SUBSCRIBE_TMPL.waybillSigned);
    }
  } else if (fulfillment === "MERCHANT_DELIVERY") {
    out.push(SUBSCRIBE_TMPL.deliveryStart);
  } else if (fulfillment === "STORE_PICKUP" || fulfillment === "NEIGHBOR_PICKUP") {
    out.push(SUBSCRIBE_TMPL.arrived);
  }
  return out.slice(0, 3);
}

export interface SubscribeResult {
  /** 用户点了「允许」的模板（每个 = 后端一次发送额度） */
  accepted: string[];
  /** 点了「拒绝」的模板（也要上报：后端记下来才不会反复弹窗） */
  rejected: string[];
}

/**
 * 在关键节点收集订阅授权（支付成功页、开团页）。
 * 小程序限制：必须由用户点击行为触发，且是一次性授权（一次「允许」只够发一条）。
 *
 * <p><b>只收集，不上报</b> —— 上报走各端自己的 api 层（shared 不依赖任何一端的 http），
 * 调用方拿到结果后必须把 accepted / rejected 各报一次 `/mp/message/subscribe`。
 */
export function requestSubscribe(tmplIds: string[]): Promise<SubscribeResult> {
  /*
   * **把没配的模板号剔掉再问。**
   *
   * 未配置时这里是 `STUB_TPL_*` 那样的占位串。微信对 tmplIds 是**整批校验**的：
   * 里面混一个不存在的号，整次调用直接 fail —— 连同批里合法的那个也拿不到授权。
   * 症状是「用户从没见过授权弹窗，后端配额恒为 0，而两端各自看都配好了」。
   *
   * 这在退款模板缺席时是必然发生的：本小程序的公共模板库里没有那一类，
   * 而支付成功页原本一次要两个。
   */
  const ids = tmplIds.filter((id) => id && !id.startsWith("STUB_"));
  if (!ids.length) {
    /*
     * **整批被剔光要喊一声。**
     *
     * 静默返回空是这条链上最贵的一个盲区：模板号没注入时（开发版/体验版小程序
     * 走 development 模式，**不加载 `.env.production`**），这里安静地什么都不做 ——
     * 弹窗不出现、不上报、后端额度恒为 0、没有任何日志。
     * 一期上线一年一条订阅消息都没发出去，就是被这个静默盖住的：
     * 开发阶段永远看不到弹窗，于是没人发现这条链从没跑过。
     *
     * 模板号现在放在 `c-app/.env`（所有模式都加载），这一句是防它再掉回去。
     */
    // #ifdef MP-WEIXIN
    console.warn("[subscribe] 模板号一个都没配（拿到的是 STUB_*），不会弹订阅授权框。"
      + " 检查 c-app/.env 里的 VITE_WX_TPL_*，且必须与后端 WX_TPL_* 同值：", tmplIds);
    // #endif
    return Promise.resolve({ accepted: [], rejected: [] });
  }

  // #ifdef MP-WEIXIN
  return new Promise((resolve) => {
    uni.requestSubscribeMessage({
      tmplIds: ids,
      success: (res) => {
        // 微信按模板逐个给结果：'accept' / 'reject' / 'ban'（被封禁的当拒绝处理）。
        // 类型声明里没有按模板名的索引签名，实际响应有 —— 以运行时形状为准
        const byTmpl = res as unknown as Record<string, string>;
        resolve({
          accepted: ids.filter((id) => byTmpl[id] === "accept"),
          rejected: ids.filter((id) => byTmpl[id] && byTmpl[id] !== "accept"),
        });
      },
      /*
       * 弹窗失败不阻塞主流程，但**要留下痕迹**。
       *
       * 真机上最常撞的是 `20004 主开关关闭`（用户在微信「设置 → 订阅消息」里
       * 把这个小程序关了）与 `20001 参数传空`。静默 resolve 的话，
       * 表现与「模板号没配」「用户点了拒绝」一模一样 —— 三种完全不同的原因
       * 收敛成同一个症状「什么都没发生」，排查时无从下手。
       */
      fail: (e) => {
        console.warn("[subscribe] 授权弹窗没能调起：", e?.errCode, e?.errMsg,
          "（20004=用户关了订阅消息总开关 · 20001=模板号传空 · "
          + "2.8.2 起必须由点击行为触发）");
        resolve({ accepted: [], rejected: [] });
      },
    });
  });
  // #endif

  // #ifndef MP-WEIXIN
  // H5/App 没有订阅消息这回事；App 的推送走 initPush
  return Promise.resolve({ accepted: [], rejected: [] });
  // #endif
}

/** 后端 notify_push_token.platform 的取值。**与后端 MsgPushToken 的常量逐字一致**。 */
// 服务端协议仍可返回存量设备的平台值。
export type PushPlatform = "APP_ANDROID" | "APP_IOS";

/**
 * 推送供应商。**与后端 PushProvider 逐字一致**。
 * 当前原生 SDK 上报 GETUI；将来海外包直连 FCM、iOS 直连 APNs 时，
 * 那些构建各自上报 "FCM" / "APNS"（后端 PushRouter 据此分发）。
 */
export type PushProvider = "GETUI" | "FCM" | "APNS";

export interface PushDevice {
  platform: PushPlatform;
  /** 当前实现上报 "GETUI"。 */
  provider: PushProvider;
  /** 供应商设备标识（个推 cid / FCM token / APNs token） */
  clientId: string;
}

/**
 * 取本机推送标识。**只在 App 构建下有值**（H5/小程序返回 null）。
 *
 * <p>拿到之后由各端上报 `/mp/push-token` 或 `/biz/push-token` —— 同 requestSubscribe，
 * shared 只负责取端能力，不碰任何一端的 http。
 *
 * <p>失败返回 null 而不是抛：推送是加速通道，取不到 clientId 不该让登录流程失败，
 * 用户照样能在消息中心看到全部通知。
 */
export function getPushDevice(): Promise<PushDevice | null> {
  // #ifdef APP-PLUS
  return new Promise((resolve) => {
    const plusApi = (globalThis as unknown as {
      plus?: {
        ios?: { importClass: (n: string) => Record<string, (...a: unknown[]) => unknown> };
      };
    }).plus;
    if (plusApi?.ios) {
      const ios = plusApi.ios;
      let iosTries = 0;
      const iosTick = () => {
        let cid = "";
        try {
          const GeTuiSdk = ios.importClass("GeTuiSdk");
          cid = ((GeTuiSdk?.clientId as (() => string) | undefined)?.() as string) || "";
        } catch {
          cid = "";
        }
        if (cid) {
          resolve({ platform: "APP_IOS", provider: "GETUI", clientId: cid });
          return;
        }
        // 约 15s 拿不到就放弃，推送是加速通道，不阻塞登录
        if (++iosTries >= 30) {
          resolve(null);
          return;
        }
        setTimeout(iosTick, 500);
      };
      iosTick();
      return;
    }

    resolve(null);
  });
  // #endif

  // #ifndef APP-PLUS
  // H5 / 小程序没有推送通道（走站内信与订阅消息）。推送只在原生 App 构建里有。
  return Promise.resolve(null);
  // #endif
}

/**
 * 注册推送点击的落点路由。App 启动时调一次。
 *
 * <p>后端在 payload 里放 `{"link":"/pages/..."}`（见 GetuiPushGateway）——
 * **点击必须能落到那一页**：一条「新订单」推送点开却停在首页，
 * 和没推没有区别，商家还得自己去翻订单列表。
 *
 * @param navigate 由各端注入（两端的路由栈与 tab 页判定不同）
 */
export function initPush(navigate: (link: string) => void): void {
  // iOS 原生通知回调通过 __onPushClick 传递目标地址。
  (globalThis as unknown as { __onPushClick?: (link: string) => void }).__onPushClick = (
    link: string,
  ) => {
    if (link) navigate(link);
  };
}
