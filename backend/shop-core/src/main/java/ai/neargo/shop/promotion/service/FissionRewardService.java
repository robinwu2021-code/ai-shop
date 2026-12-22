package ai.neargo.shop.promotion.service;

/**
 * 邀请奖：好友首单付清满期限（{@code shop.fission.reward-after-days}，默认 7 天）、期间没有整单退掉，双方才得券；
 * 发出后不收回（用户 2026-12-22 定）。
 *
 * <p>首单 = 付清时间最早的那张门店订单，线上与柜台都算。首单整单退掉，这次邀请就无效，后面的单不再顶上。
 */
public interface FissionRewardService {

    /** 好友付清了一张单。事件可能乱序到达，始终留付清时间最早的那张；重复调用不改变结果。 */
    void onOrderPaid(String inviteeNo, String orderNo, long paidAtMs);

    /** 好友的一张单已全部退完。只有它是首单、且还在期限内，邀请才作废。 */
    void onOrderFullyRefunded(String inviteeNo, String orderNo);

    /**
     * 给到期的邀请发奖，发不出的记下原因、过后重试。重复调用、漏跑后补跑，每一方都只得一次。
     *
     * @param limit 本次最多处理多少条邀请
     */
    Result grantDue(int limit);

    /** @param granted 双方都已发出的邀请数  @param failed 没发成、留待重试的邀请数 */
    record Result(int granted, int failed) {
    }
}
