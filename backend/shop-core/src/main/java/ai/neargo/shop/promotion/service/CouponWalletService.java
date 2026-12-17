package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.CouponVOs.CustomerCoupon;
import ai.neargo.shop.promotion.dto.CouponVOs.HeldCoupon;
import ai.neargo.shop.promotion.dto.CouponVOs.MyCouponVO;
import java.util.List;

/** 顾客看券：能领的、手里有的（会员营销库）。 */
public interface CouponWalletService {

    /** 领券中心。{@code userNo} 为空是游客 */
    List<CustomerCoupon> center(String userNo);

    /** 手里下单可抵扣的券，含已用与过期 */
    List<HeldCoupon> held(String userNo);

    HeldCoupon held(String userNo, String userCouponNo);

    /** 整个券包，含到店券与核销码。过期的也返回：券包里突然少一张，顾客会以为被吞了 */
    List<MyCouponVO> all(String userNo);
}
