package ai.neargo.shop.portal.mp;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.promotion.dto.CouponVOs.MyCouponVO;
import ai.neargo.shop.promotion.service.CouponWalletService;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 买家的整个券包，含到店核销码与剩余次数。
 *
 * <p>与 {@code /mp/coupon/mine} 分开：那一个只给下单能抵扣的券，形状里放不下核销码和次数。
 */
@Profile("api")
@RestController
public class MpMyCouponController {

    private final CouponWalletService wallet;

    public MpMyCouponController(CouponWalletService wallet) {
        this.wallet = wallet;
    }

    /** 过期的也返回，由端上折叠 —— 券包里突然少一张，用户会认为平台吞了它 */
    @GetMapping("/mp/my-coupons")
    public List<MyCouponVO> mine() {
        return wallet.all(SecurityUtils.currentUserNo());
    }
}
