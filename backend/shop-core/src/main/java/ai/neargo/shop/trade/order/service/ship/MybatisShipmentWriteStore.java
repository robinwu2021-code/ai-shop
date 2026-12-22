package ai.neargo.shop.trade.order.service.ship;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdStatusLog;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.transition.Operator;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

import java.util.List;

/** Explicit row-ID writes fail closed on zero rows so the surrounding primary transaction rolls back. */
@Component
public class MybatisShipmentWriteStore implements ShipmentWriteStore {
    private final OrderItemMapper items;
    private final StoreOrderMapper orders;
    private final TradeStatusWriter statuses;

    public MybatisShipmentWriteStore(OrderItemMapper items, StoreOrderMapper orders,
                                     TradeStatusWriter statuses) {
        this.items = items;
        this.orders = orders;
        this.statuses = statuses;
    }

    @Override
    public void bindItems(List<OrdItem> rows) {
        for (OrdItem item : rows) {
            requireOne(DataScopeContext.executeWithoutScope(() -> items.update(null,
                    Wrappers.<OrdItem>lambdaUpdate().eq(OrdItem::getId, item.getId())
                            .eq(OrdItem::getStoreOrderNo, item.getStoreOrderNo()).eq(OrdItem::getVersion, item.getVersion())
                            .set(OrdItem::getShipmentNo, item.getShipmentNo())
                            .set(OrdItem::getShippedQty, item.getShippedQty())
                            .set(OrdItem::getVersion, item.getVersion() + 1))));
        }
    }

    @Override
    public void corrected(OrderDispatch old, Operator operator, String reason) {
        statuses.waybillCorrected(old, OrdStatusLog.BY_PLATFORM.equals(operator.type()) ? Actor.PLATFORM : Actor.MERCHANT,
                operator.no(), reason);
    }

    @Override
    public void saveExpress(OrdSubOrder order, String carrier, String waybillNo) {
        requireOne(DataScopeContext.executeWithoutScope(() -> orders.update(null,
                Wrappers.<OrdSubOrder>lambdaUpdate().eq(OrdSubOrder::getId, order.getId())
                        .eq(OrdSubOrder::getVersion, order.getVersion())
                        .set(OrdSubOrder::getExpressCompany, carrier).set(OrdSubOrder::getExpressNo, waybillNo)
                        .set(OrdSubOrder::getVersion, order.getVersion() + 1))));
        order.setExpressCompany(carrier);
        order.setExpressNo(waybillNo);
        order.setVersion(order.getVersion() + 1);
    }

    private static void requireOne(int rows) {
        if (rows != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }
}
