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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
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
        return facts(List.of(storeOrderNo)).stream().findFirst().orElse(null);
    }

    @Override
    public List<OrderFact> paidWithCards(long paidFrom, long paidTo, String after, int limit) {
        return facts(DataScopeContext.executeWithoutScope(() ->
                orders.paidWithType(TimesCardSalePort.GOODS_TYPE, paidFrom, paidTo, after, limit)));
    }

    private List<OrderFact> facts(List<String> storeOrderNos) {
        if (storeOrderNos.isEmpty()) {
            return List.of();
        }
        return DataScopeContext.executeWithoutScope(() -> {
            List<OrdSubOrder> subs = orders.selectList(Wrappers.<OrdSubOrder>lambdaQuery()
                    .in(OrdSubOrder::getStoreOrderNo, storeOrderNos).orderByAsc(OrdSubOrder::getStoreOrderNo));
            Map<String, List<CardLine>> cards = items.selectList(Wrappers.<OrdItem>lambdaQuery()
                            .in(OrdItem::getStoreOrderNo, storeOrderNos)
                            .eq(OrdItem::getCategoryType, TimesCardSalePort.GOODS_TYPE)).stream()
                    .collect(Collectors.groupingBy(OrdItem::getStoreOrderNo,
                            Collectors.mapping(TimesCardOrderPortImpl::line, Collectors.toList())));
            Map<String, Long> groupPaidAt = groupPaidAt(subs);
            return subs.stream().map(sub -> fact(sub, cards.getOrDefault(sub.getStoreOrderNo(), List.of()),
                    groupPaidAt)).toList();
        });
    }

    private static CardLine line(OrdItem i) {
        return new CardLine(String.valueOf(i.getId()), i.getSkuNo(), i.getQty(),
                i.getRefundedQty() == null ? 0 : i.getRefundedQty());
    }

    private static OrderFact fact(OrdSubOrder sub, List<CardLine> cards, Map<String, Long> groupPaidAt) {
        boolean closed = OrdSubOrder.REFUNDED.equals(sub.getStatus()) || OrdSubOrder.CANCELLED.equals(sub.getStatus());
        Long paidAt = sub.getPaidAt() != null ? sub.getPaidAt() : groupPaidAt.get(sub.getPayGroupNo());
        return new OrderFact(sub.getStoreOrderNo(), sub.getUserNo(), sub.getEntityNo(), sub.getStoreNo(),
                sub.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                paidAt == null ? 0 : paidAt, closed, cards);
    }

    /** 线上单的付清时间在合并支付单上 */
    private Map<String, Long> groupPaidAt(List<OrdSubOrder> subs) {
        List<String> groupNos = subs.stream().filter(s -> s.getPaidAt() == null && s.getPayGroupNo() != null)
                .map(OrdSubOrder::getPayGroupNo).distinct().toList();
        Map<String, Long> paidAt = new HashMap<>();
        if (!groupNos.isEmpty()) {
            payGroups.selectList(Wrappers.<OrdOrder>lambdaQuery().in(OrdOrder::getPayGroupNo, groupNos))
                    .forEach(g -> paidAt.put(g.getPayGroupNo(), g.getPaidAt()));
        }
        return paidAt;
    }
}
