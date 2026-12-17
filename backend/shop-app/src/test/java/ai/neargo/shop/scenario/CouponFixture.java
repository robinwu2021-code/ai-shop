package ai.neargo.shop.scenario;

import ai.neargo.shop.promotion.dto.CouponVOs.CouponSaveCmd;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import java.util.List;

/** 会员营销库里一张能领、能下单抵扣的券：昨天起、30 天内有效，全店，一次性。 */
record CouponFixture(CouponTemplateService coupons) {

    static final String PLATFORM = PmtActivity.PLATFORM_ENTITY;
    private static final long DAY = 86_400_000L;

    /** @return 券号 */
    String cash(String entityNo, String title, long face, long threshold, int total, int perUser) {
        return save(entityNo, title, PmtCoupon.CASH, face, null, threshold, total, perUser);
    }

    /** @param rate 万分比：8500 = 八五折 */
    String percent(String entityNo, String title, int rate, long cap) {
        return save(entityNo, title, PmtCoupon.PERCENT, rate, cap, 0L, 100, 1);
    }

    private String save(String entityNo, String title, String mode, long value, Long cap, long threshold, int total, int perUser) {
        long now = System.currentTimeMillis();
        return coupons.save(entityNo, new CouponSaveCmd(null, title, mode, value, cap, null, threshold, null,
                PmtCoupon.SCOPE_ALL, List.of(), null, PmtCoupon.ABSOLUTE, now - DAY, now + 30 * DAY, null,
                PmtCoupon.ISSUE_CENTER, PmtCoupon.REDEEM_ORDER, 1, total, perUser, null), "OP").couponNo();
    }
}
