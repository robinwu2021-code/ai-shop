package ai.neargo.shop.trade.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.marketing.TimesCardSalePort;
import ai.neargo.shop.spi.trade.TimesCardOrderPort;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.ZoneId;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class TimesCardOrderPortImpl implements TimesCardOrderPort {

    private final SubOrderMapper orders;
    private final OrderItemMapper items;
    private final OrderMapper payGroups;

    public TimesCardOrderPortImpl(SubOrderMapper orders, OrderItemMapper items, OrderMapper payGroups) {
        this.orders = orders;
        this.items = items;
        this.payGroups = payGroups;
    }

    @Override
    public OrderFact find(String storeOrderNo) {
        return DataScopeContext.executeWithoutScope(() -> {
            OrdSubOrder sub = orders.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                    .eq(OrdSubOrder::getStoreOrderNo, storeOrderNo));
            return sub == null ? null : fact(sub);
        });
    }

    private OrderFact fact(OrdSubOrder sub) {
        List<CardLine> cards = items.selectList(Wrappers.<OrdItem>lambdaQuery()
                        .eq(OrdItem::getStoreOrderNo, sub.getStoreOrderNo())
                        .eq(OrdItem::getCategoryType, TimesCardSalePort.GOODS_TYPE)).stream()
                .map(i -> new CardLine(String.valueOf(i.getId()), i.getSkuNo(), i.getQty(),
                        i.getRefundedQty() == null ? 0 : i.getRefundedQty())).toList();
        boolean closed = OrdSubOrder.REFUNDED.equals(sub.getStatus()) || OrdSubOrder.CANCELLED.equals(sub.getStatus());
        return new OrderFact(sub.getStoreOrderNo(), sub.getUserNo(), sub.getEntityNo(), sub.getStoreNo(),
                sub.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                cards.isEmpty() ? 0 : paidAt(sub), closed, cards);
    }

    /** 线上单的付清时间在合并支付单上 */
    private long paidAt(OrdSubOrder sub) {
        if (sub.getPaidAt() != null || sub.getPayGroupNo() == null) {
            return sub.getPaidAt() == null ? 0 : sub.getPaidAt();
        }
        OrdOrder group = payGroups.selectOne(Wrappers.<OrdOrder>lambdaQuery()
                .eq(OrdOrder::getPayGroupNo, sub.getPayGroupNo()));
        return group == null || group.getPaidAt() == null ? 0 : group.getPaidAt();
    }
}
