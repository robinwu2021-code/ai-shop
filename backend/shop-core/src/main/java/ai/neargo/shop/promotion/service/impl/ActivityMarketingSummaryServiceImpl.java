package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.promotion.mapper.EntUsageMapper;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.promotion.service.ActivityMarketingSummaryService;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

/** Store-limited staff cannot discover another store's amounts through merchant-wide totals. */
@Service
public class ActivityMarketingSummaryServiceImpl implements ActivityMarketingSummaryService {
    private static final String ORDER_DISCOUNT = "ORDER_DISCOUNT";
    private static final String COUPON_DISCOUNT = "COUPON_DISCOUNT";
    private static final String RIGHTS_USED = "RIGHTS_USED";

    private final EntUsageMapper usages;
    private final MerchantScopeFactsPort merchants;
    public ActivityMarketingSummaryServiceImpl(EntUsageMapper usages, MerchantScopeFactsPort merchants) {
        this.usages = usages; this.merchants = merchants;
    }
    @Override public Summary summarize(ActivityActor actor, String storeNo, String activityNo, Instant from, Instant to) {
        if (from == null || to == null || !to.isAfter(from) || Duration.between(from, to).toDays() > 366) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        List<String> stores = actor.allowedStores() == null ? null : new ArrayList<>(actor.allowedStores());
        if (storeNo != null) {
            if ((stores != null && !stores.contains(storeNo))
                    || !merchants.storesOwned(actor.tenantNo(), actor.entityNo(), Set.of(storeNo))) {
                throw BizException.of(ErrorCode.NOT_FOUND);
            }
            stores = List.of(storeNo);
        }
        if (stores != null && stores.isEmpty()) return new Summary(from, to, List.of());
        List<String> within = stores;
        LocalDateTime start = LocalDateTime.ofInstant(from, ZoneOffset.UTC);
        LocalDateTime end = LocalDateTime.ofInstant(to, ZoneOffset.UTC);
        return DataScopeContext.executeWithoutScope(() -> {
            List<Metric> metrics = new ArrayList<>();
            for (var row : usages.activityDiscounts(
                    actor.tenantNo(), actor.entityNo(), within, activityNo, start, end)) {
                metrics.add(new Metric(ORDER_DISCOUNT, row.currency(), row.amountMinor(), row.orders()));
            }
            long units = 0;
            long uses = 0;
            for (var row : usages.activityCoupons(
                    actor.tenantNo(), actor.entityNo(), within, activityNo, start, end)) {
                if (row.discounts() > 0) {
                    metrics.add(new Metric(COUPON_DISCOUNT, row.currency(), row.amountMinor(), row.discounts()));
                }
                units += row.units();
                uses += row.uses();
            }
            if (uses > 0) {
                metrics.add(new Metric(RIGHTS_USED, null, null, uses, units));
            }
            return new Summary(from, to, metrics);
        });
    }
}
