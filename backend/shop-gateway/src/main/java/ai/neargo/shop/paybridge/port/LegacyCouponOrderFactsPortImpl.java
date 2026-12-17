package ai.neargo.shop.paybridge.port;

import ai.neargo.shop.marketing.coupon.CouponService;
import ai.neargo.shop.promotion.service.CouponAllocService;
import ai.neargo.shop.promotion.service.CouponUseService;
import ai.neargo.shop.spi.marketing.LegacyCouponOrderFactsPort;
import org.springframework.stereotype.Component;

/** Only the composition root knows both legacy owners; neither domain reads the other's tables. */
@Component
public class LegacyCouponOrderFactsPortImpl implements LegacyCouponOrderFactsPort {
    private final CouponService legacy;
    private final CouponAllocService promotion;
    private final CouponUseService uses;
    public LegacyCouponOrderFactsPortImpl(CouponService legacy, CouponAllocService promotion, CouponUseService uses) {
        this.legacy = legacy;
        this.promotion = promotion;
        this.uses = uses;
    }
    @Override
    public boolean hasActiveBinding(String tenantNo, String orderNo) {
        return uses.boundTo(orderNo) || legacy.hasActiveBinding(tenantNo, orderNo) || promotion.hasActiveBinding(tenantNo, orderNo);
    }
}
