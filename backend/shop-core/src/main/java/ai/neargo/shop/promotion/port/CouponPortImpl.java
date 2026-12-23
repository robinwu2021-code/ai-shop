package ai.neargo.shop.promotion.port;

import ai.neargo.shop.promotion.service.CouponUseService;
import ai.neargo.shop.spi.marketing.CouponPort;
import java.util.List;
import org.springframework.stereotype.Component;

/** 下单用券。券只有一处：会员营销库的 {@code ent_*}；没选券的单在这里直接放过。 */
@Component
public class CouponPortImpl implements CouponPort {

    private final CouponUseService uses;

    public CouponPortImpl(CouponUseService uses) {
        this.uses = uses;
    }

    @Override
    public Allocation allocate(String userNo, String userCouponNo, List<MerchantAmount> groups) {
        return none(userCouponNo) ? Allocation.none() : uses.quote(userNo, userCouponNo, groups);
    }

    @Override
    public void markUsed(String userNo, String userCouponNo, String orderNo, Allocation allocation) {
        if (!none(userCouponNo)) {
            uses.use(userNo, userCouponNo, orderNo, allocation);
        }
    }

    @Override
    public void release(String orderNo) {
        uses.giveBack(orderNo);
    }

    @Override
    public List<String> heldUsable(String userNo) {
        return uses.usable(userNo);
    }

    @Override
    public String returnedTitleOf(String orderNo) {
        return uses.returnedTitle(orderNo);
    }

    @Override
    public UsedCoupon usedOf(String orderNo) {
        return uses.used(orderNo);
    }

    private static boolean none(String userCouponNo) {
        return userCouponNo == null || userCouponNo.isBlank();
    }
}
