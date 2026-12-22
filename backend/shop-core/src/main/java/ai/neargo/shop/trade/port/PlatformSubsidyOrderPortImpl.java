package ai.neargo.shop.trade.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.PayChannels;
import ai.neargo.shop.spi.trade.PlatformSubsidyOrderPort;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.order.StoreOrderValues;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

@Component
public class PlatformSubsidyOrderPortImpl implements PlatformSubsidyOrderPort {

    private final SubOrderMapper orders;
    private final OrderItemMapper items;
    private final OrderMapper payGroups;

    public PlatformSubsidyOrderPortImpl(SubOrderMapper orders, OrderItemMapper items, OrderMapper payGroups) {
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
        // 收款渠道和线上单的付清时间在合并支付单上；柜台单没有合并支付单
        OrdOrder group = sub.getPayGroupNo() == null ? null : payGroups.selectOne(Wrappers.<OrdOrder>lambdaQuery()
                .eq(OrdOrder::getPayGroupNo, sub.getPayGroupNo()));
        long paidAt = nz(sub.getPaidAt());
        if (paidAt == 0 && group != null) {
            paidAt = nz(group.getPaidAt());
        }
        long refundedGoods = items.selectList(Wrappers.<OrdItem>lambdaQuery()
                        .eq(OrdItem::getStoreOrderNo, sub.getStoreOrderNo())).stream()
                .mapToLong(item -> nz(item.getRefundedMinor())).sum();
        boolean closed = OrdSubOrder.REFUNDED.equals(sub.getStatus()) || OrdSubOrder.CANCELLED.equals(sub.getStatus());
        boolean offline = StoreOrderValues.Admission.MANUAL_OFFLINE.equals(sub.getAdmissionKind())
                || group != null && PayChannels.OFFLINE.equals(group.getPayChannel());
        return new OrderFact(sub.getTenantNo(), sub.getStoreOrderNo(), sub.getPayGroupNo(), sub.getEntityNo(),
                sub.getStoreNo(), sub.getCurrency(), nz(sub.getDiscountPlatform()),
                nz(sub.getPayAmount()) - nz(sub.getFreightAmount()), refundedGoods, paidAt > 0, closed, offline, paidAt);
    }

    private static long nz(Long value) {
        return value == null ? 0L : value;
    }
}
