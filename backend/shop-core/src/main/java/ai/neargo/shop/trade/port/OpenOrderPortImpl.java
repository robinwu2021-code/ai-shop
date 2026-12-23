package ai.neargo.shop.trade.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.trade.OpenOrderPort;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.MoneySummaryMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * {@link OpenOrderPort} 的实现。
 *
 * <p><b>判据是「终态之外的一切」，不是列举进行中的状态。</b>
 * 反过来写（`in(WAIT_PAY, PAID, FULFILLING)`）的话，将来加一个新状态就会被漏掉，
 * 而漏掉的表现是「有在途单的人也能注销」—— 那正是这道闸要防的事，
 * 且不报错、要等他来找货才发现。
 */
@Component
public class OpenOrderPortImpl implements OpenOrderPort {

    /** 终态：钱与货都已了结，注销不影响任何人 */
    private static final List<String> SETTLED =
            List.of(OrdSubOrder.COMPLETED, OrdSubOrder.CANCELLED, OrdSubOrder.REFUNDED);
    /** 先吃后付的点菜单不会走到终态，看它收清没有；没付的仍算在途 */
    private static final String NOT_CONCLUDED_BATCH = "NOT (order_kind = 'DINE_BATCH' AND pay_state <> 'UNPAID')";

    private final StoreOrderMapper subOrderMapper;
    private final ai.neargo.shop.trade.order.mapper.AfterSaleMapper afterSales;
    private final MoneySummaryMapper money;

    public OpenOrderPortImpl(StoreOrderMapper subOrderMapper,
                             ai.neargo.shop.trade.order.mapper.AfterSaleMapper afterSales,
                             MoneySummaryMapper money) {
        this.subOrderMapper = subOrderMapper;
        this.afterSales = afterSales;
        this.money = money;
    }

    @Override
    public long countOpenAfterSalesByStore(String storeNo) {
        if (storeNo == null || storeNo.isBlank()) {
            return 0;
        }
        return ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(
                () -> afterSales.countOpenByStore(storeNo));
    }

    @Override
    public boolean collectedThroughPay(String entityNo) {
        return DataScopeContext.executeWithoutScope(() -> money.collectedThroughPay(entityNo) > 0);
    }

    @Override
    public boolean hasOpenOrders(String userNo) {
        if (userNo == null || userNo.isBlank()) {
            return false;
        }
        Long n = subOrderMapper.selectCount(Wrappers.<OrdSubOrder>lambdaQuery()
                .eq(OrdSubOrder::getUserNo, userNo)
                .notIn(OrdSubOrder::getStatus, SETTLED)
                .apply(NOT_CONCLUDED_BATCH));
        return n != null && n > 0;
    }

    @Override
    public long countOpenByStore(String storeNo) {
        if (storeNo == null || storeNo.isBlank()) {
            return 0;
        }
        // 套餐页按门店点名，不受当前请求的数据域收窄（店主看的是主体下全部被压的店）
        Long n = ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() ->
                subOrderMapper.selectCount(Wrappers.<OrdSubOrder>lambdaQuery()
                        .eq(OrdSubOrder::getStoreNo, storeNo)
                        .notIn(OrdSubOrder::getStatus, SETTLED)
                        .apply(NOT_CONCLUDED_BATCH)));
        return n == null ? 0 : n;
    }
}
