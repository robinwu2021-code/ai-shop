package ai.neargo.shop.trade.order.service.ship;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.machine.aftersale.AfterSaleStatus;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

import java.util.List;

/** Read current shipping eligibility only after locking the child used by other order writers. */
@Component
public class MybatisShipmentReadStore implements ShipmentReadStore {
    private final StatusCasMapper locks;
    private final PaymentMapper payments;
    private final OrderItemMapper items;
    private final StoreOrderMapper orders;
    private final AfterSaleMapper afterSales;

    public MybatisShipmentReadStore(StatusCasMapper locks, PaymentMapper payments, OrderItemMapper items,
                                    StoreOrderMapper orders, AfterSaleMapper afterSales) {
        this.locks = locks;
        this.payments = payments;
        this.items = items;
        this.orders = orders;
        this.afterSales = afterSales;
    }

    @Override
    public OrdSubOrder findOrder(String subOrderNo) {
        return DataScopeContext.executeWithoutScope(() -> locks.lockOrder(subOrderNo));
    }

    /** Paid status is reread after child serialization, rather than trusted from the caller snapshot. */
    public boolean parentPaid(String orderNo) {
        OrdOrder payment = DataScopeContext.executeWithoutScope(() -> payments.selectOne(
                Wrappers.<OrdOrder>lambdaQuery().eq(OrdOrder::getPayGroupNo, orderNo).last("LIMIT 1")));
        return payment != null && OrdOrder.PAID.equals(payment.getStatus());
    }

    /** A slot blocks new refunds first; legacy active rows still enforce the same guard. */
    public boolean openAfterSale(OrdSubOrder order) {
        if (DataScopeContext.executeWithoutScope(() -> locks.openAfterSaleNo(order.getStoreOrderNo())) != null) {
            return true;
        }
        Long count = DataScopeContext.executeWithoutScope(() -> afterSales.selectCount(
                Wrappers.<OrdAfterSale>lambdaQuery().eq(OrdAfterSale::getStoreOrderNo, order.getStoreOrderNo())
                        .notIn(OrdAfterSale::getStatus, AfterSaleStatus.ENDED)
                        .apply(OrdAfterSale.CUSTOMER_ONLY)));
        return count != null && count > 0;
    }

    @Override
    public List<OrdItem> itemsOf(String subOrderNo) {
        return DataScopeContext.executeWithoutScope(() -> items.selectList(Wrappers.<OrdItem>lambdaQuery()
                .eq(OrdItem::getStoreOrderNo, subOrderNo).orderByAsc(OrdItem::getId)));
    }

    @Override
    public boolean waybillTaken(String carrier, String waybillNo, String subOrderNo) {
        return DataScopeContext.executeWithoutScope(() -> orders.exists(Wrappers.<OrdSubOrder>lambdaQuery()
                .eq(OrdSubOrder::getExpressNo, waybillNo).eq(OrdSubOrder::getExpressCompany, carrier)
                .eq(OrdSubOrder::getFulfillment, OrdSubOrder.EXPRESS)
                .ne(OrdSubOrder::getStoreOrderNo, subOrderNo)));
    }
}
