package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.entity.EntUseIntent;
import java.util.List;

/**
 * 到店核销（P6）：买家出示码、店员扫或输入、当场核销。
 *
 * <p><b>两条硬规则</b>，都写在 {@code TDD-券与活动模型} §4 里：
 * <ol>
 *   <li>{@code STORE_CODE} 券<b>不参与下单算价</b> —— 一张券两条路一定会被用两次，
 *       而对账时谁也说不清是重复核销还是重复抵扣。这条堵在
 *       {@code CouponUseService#quote} 里。</li>
 *   <li><b>兑换券核销不可撤销</b>：东西已经给出去了。要退只能商家手工补发一张，留痕。
 *       次卡扣的是次数，扣错了可以撤销（{@link #cancel}）。</li>
 * </ol>
 */
public interface CouponRedeemService {

    /**
     * 按核销码查这张券能不能核销（<b>先看后核</b>）。
     *
     * <p>店员要先看到「这是谁的、什么券、还剩几次」再按 —— 扫完直接扣的话，
     * 扫错一张就没有回头路（见上面第 2 条）。
     */
    default RedeemView peek(String entityNo, String code) {
        return peek(entityNo, code, null);
    }

    /** @param storeNo 在哪家店核销，用来判断适用门店；为空就不判 */
    RedeemView peek(String entityNo, String code, String storeNo);

    /**
     * 核销一次。
     *
     * @param storeNo    在哪家门店核销的。**必须记** —— 多店主体对账时要知道货从哪儿出
     * @param operatorNo 哪个店员。不可逆动作必须记名
     */
    default RedeemResult redeem(String entityNo, String code, String storeNo, String operatorNo) {
        return redeem(RedeemCommand.byCode(entityNo, storeNo, operatorNo, code, 1, null, null));
    }

    /** 扣次的唯一入口：店员扫码、行业按卡号，走的都是这里 */
    RedeemResult redeem(RedeemCommand command);

    /** 撤销一次次卡扣次，次数退回；重复撤销只退一次。只能在扣次的那家店撤 */
    RedeemResult cancel(String entityNo, String storeNo, String usageNo, String operatorNo);

    /** 业务单取消后，把它扣过的次数都退回；重复调用只退一次。没扣过返回 false */
    boolean giveBack(String entityNo, String sourceType, String sourceNo);

    /** 这个人在这家店用得了的次卡，快到期的在前 */
    List<HeldCard> cards(String entityNo, String storeNo, String userNo, String goodsNo);

    /**
     * @param code       核销码；与 {@code cardNo} 给一个
     * @param cardNo     卡号，行业拿会员的卡列表直接扣时用
     * @param goodsNo    用在哪个商品；次卡限了不止一种商品时必填
     * @param requestKey 同一个键只扣一次；为空时 3 秒内重复点击算同一次
     * @param sourceNo   来源单号；当面核销没有单号时为空
     */
    record RedeemCommand(String entityNo, String storeNo, String operatorNo, String code, String cardNo, int units,
                         String goodsNo, String requestKey, String sourceType, String sourceNo) {

        /** 顾客当面出示码 */
        public static RedeemCommand byCode(String entityNo, String storeNo, String operatorNo, String code, int units,
                                           String goodsNo, String requestKey) {
            return new RedeemCommand(entityNo, storeNo, operatorNo, code, null, units, goodsNo, requestKey,
                    EntUseIntent.EXCHANGE, null);
        }
    }

    record HeldCard(String cardNo, String title, int total, int remaining, long expireAt, List<String> goodsNos) {
    }

    /**
     * @param remaining 还能核销几次（次卡）。一次性券是 1 或 0
     * @param reason    不能核销时的原因码，能核销时为空
     * @param phoneMasked 券主人的脱敏号 138****8000，店员据此当面核对是不是本人
     * @param kind     PAID_CARD 次卡 / STORE_EXCHANGE 兑换券
     * @param goodsNos 次卡只能用在这几个商品上；空 = 不限
     */
    record RedeemView(String userCouponNo, String couponNo, String title, String benefitText,
                      String phoneTail, String phoneMasked, long expireAt, int timesTotal, int timesUsed,
                      int remaining, boolean redeemable, String reason, String kind, List<String> goodsNos) {
    }

    /**
     * @param duplicated 命中 3 秒幂等窗口 —— <b>店员连点了两下</b>，不是第二次核销。
     *                   返回上一次的结果而不是报错：报错会让他以为没成功，再点一次
     * @param usageNo    这一次的使用记录号，撤销次卡时用；没带请求键的重复点击为空
     */
    record RedeemResult(String userCouponNo, int timesUsed, int remaining, boolean usedUp,
                        boolean duplicated, String usageNo) {
    }
}
