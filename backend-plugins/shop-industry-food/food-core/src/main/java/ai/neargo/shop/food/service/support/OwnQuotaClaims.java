package ai.neargo.shop.food.service.support;

import ai.neargo.shop.food.dto.SalesQuotaClaimVO;
import ai.neargo.shop.spi.product.industry.SalesQuotaPort;
import java.util.List;
import java.util.function.Supplier;

/**
 * 正在送的这一批自己占下的限量。送单先占限量、零售建单时再重算一遍价格事实：不把自己占的加回去，
 * 就和占之前的报价对不上，正好卖完时还会被当成沽清。
 *
 * <p>菜单与价格事实分开读限量，用线程内的范围让两处看到同一份，不改对外接口。
 */
public final class OwnQuotaClaims {
    private static final ThreadLocal<List<SalesQuotaClaimVO>> HELD = ThreadLocal.withInitial(List::of);

    private OwnQuotaClaims() { }

    public static <T> T during(List<SalesQuotaClaimVO> held, Supplier<T> read) {
        var outer = HELD.get();
        HELD.set(held);
        try {
            return read.get();
        } finally {
            HELD.set(outer);
        }
    }

    /** 这条规则占之前的样子：占一次份数加上去、版本加一，这里照样退回去。别人占的不动。 */
    public static SalesQuotaPort.Restriction before(SalesQuotaPort.Restriction row) {
        for (var claim : HELD.get()) {
            if (!claim.restrictionNo().equals(row.restrictionNo())) continue;
            var reserved = row.reservedQty().subtract(claim.quantity());
            if (reserved.signum() < 0) return row;
            return new SalesQuotaPort.Restriction(row.entityNo(), row.restrictionNo(), row.storeNo(), row.skuNo(),
                    row.mode(), row.businessDate(), row.quotaQty(), reserved, row.consumedQty(), row.startsAt(),
                    row.expiresAt(), row.status(), row.reason(), row.orderSource(), row.fulfillment(),
                    row.version() - 1);
        }
        return row;
    }
}
