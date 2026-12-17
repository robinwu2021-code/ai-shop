package ai.neargo.shop.promotion.service;

import ai.neargo.shop.spi.marketing.CouponPort;
import java.util.List;

/**
 * 下单用券（会员营销库 {@code ent_use_intent} / {@code ent_usage}）。
 *
 * <p>订单在交易库，券在会员营销库，没有共同事务：下单时先占住券，订单提交成功再算用掉，失败就放开；
 * 进程死在两步之间的，由 {@link #recoverPending} 按「订单在不在」收尾。
 */
public interface CouponUseService {

    boolean owns(String userNo, String userCouponNo);

    /** 能减多少、怎么分。用不了抛 COUPON_NOT_APPLICABLE */
    CouponPort.Allocation quote(String userNo, String userCouponNo, List<CouponPort.MerchantAmount> groups);

    /** 柜台结账只支持全店、单次、无件数门槛的抵扣券，其余抛 CHECKOUT_UNSUPPORTED_SELECTION */
    void requireOrdinary(String userNo, String userCouponNo);

    /** 在下单事务里调用：占住这张券，随订单的结局算用掉或放开 */
    void use(String userNo, String userCouponNo, String orderNo, CouponPort.Allocation allocation);

    /**
     * 订单取消、关闭或整单退款，把券退回去。重复调用只退一次。
     *
     * @return 这一单用过这里的券没有
     */
    boolean giveBack(String orderNo);

    List<String> usable(String userNo);

    boolean boundTo(String orderNo);

    /** 这一单正用着的券名；没有返回空 */
    String usedTitle(String orderNo);

    /** 这一单用过、现在已回到券包的券名；没有返回空 */
    String returnedTitle(String orderNo);

    int recoverPending(int limit);
}
