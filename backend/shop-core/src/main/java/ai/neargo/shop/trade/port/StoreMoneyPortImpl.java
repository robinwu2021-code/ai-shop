package ai.neargo.shop.trade.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.spi.trade.StoreMoneyPort;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.trade.mapper.MoneySummaryMapper;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** 门店收款合计：口径与 {@link MoneySummaryMapper} 的汇总同源，只是按时刻查、能排除行业、不算异常收款 */
@Component
public class StoreMoneyPortImpl implements StoreMoneyPort {
    private static final Logger log = LoggerFactory.getLogger(StoreMoneyPortImpl.class);

    private final MoneySummaryMapper mapper;
    private final MerchantScopeFactsPort stores;

    public StoreMoneyPortImpl(MoneySummaryMapper mapper, MerchantScopeFactsPort stores) {
        this.mapper = mapper;
        this.stores = stores;
    }

    @Override
    public Money summary(Query q) {
        if (!q.from().isBefore(q.to())) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (!stores.storesOwned("MAIN", q.entityNo(), Set.of(q.storeNo()))) throw BizException.of(ErrorCode.NOT_FOUND);
        var days = BusinessCalendar.current().between(q.from(), q.to());
        return DataScopeContext.executeWithoutScope(() -> {
            var paid = mapper.orderMoney(q, days);
            if (paid.orphanCount() > 0) {
                log.warn("[store-money] 门店 {} 有 {} 笔收款写了单号却找不到订单，没算进合计", q.storeNo(), paid.orphanCount());
            }
            return new Money(paid.orderCount(), paid.collectedMinor(),
                    Math.addExact(paid.refundedMinor(), mapper.onlineRefunded(q, days)));
        });
    }
}
