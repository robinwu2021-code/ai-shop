package ai.neargo.shop.trade.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.spi.trade.MemberPurchasePort;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.TransactedOrders;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** 见 {@link MemberPurchasePort}。订单按买家登记数据域，而会话是商家，所以绕开数据域、每条查询显式带主体。 */
@Component
public class MemberPurchasePortImpl implements MemberPurchasePort {

    private final StoreOrderMapper orders;
    private final OrderItemMapper items;

    public MemberPurchasePortImpl(StoreOrderMapper orders, OrderItemMapper items) {
        this.orders = orders;
        this.items = items;
    }

    @Override
    public PageData<Purchase> purchases(String userNo, List<String> orderNos, String entityNo, String storeNo,
                                        long page, long size) {
        return DataScopeContext.executeWithoutScope(() -> {
            Page<OrdSubOrder> found = orders.selectPage(Page.of(page, size),
                    transacted(Wrappers.<OrdSubOrder>lambdaQuery(), entityNo, storeNo)
                            .and(his -> his.eq(userNo != null, OrdSubOrder::getUserNo, userNo).or(userNo != null
                                    && !orderNos.isEmpty())
                                    .in(!orderNos.isEmpty(), OrdSubOrder::getStoreOrderNo, orderNos))
                            .orderByDesc(OrdSubOrder::getId));
            Map<String, List<Line>> lines = lines(found.getRecords());
            return PageData.of(found.getRecords().stream()
                    .map(o -> purchase(o, lines.getOrDefault(o.getStoreOrderNo(), List.of()))).toList(),
                    found.getTotal(), page, size);
        });
    }

    @Override
    public List<String> buyers(String entityNo, String storeNo) {
        return DataScopeContext.executeWithoutScope(() -> orders.<String>selectObjs(
                transacted(new QueryWrapper<OrdSubOrder>().select("DISTINCT user_no").lambda(), entityNo, storeNo)
                        .isNotNull(OrdSubOrder::getUserNo)));
    }

    private static LambdaQueryWrapper<OrdSubOrder> transacted(LambdaQueryWrapper<OrdSubOrder> query,
            String entityNo, String storeNo) {
        return TransactedOrders.where(query)
                .eq(OrdSubOrder::getEntityNo, entityNo)
                .eq(storeNo != null, OrdSubOrder::getStoreNo, storeNo);
    }

    private Map<String, List<Line>> lines(List<OrdSubOrder> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        return items.selectList(Wrappers.<OrdItem>lambdaQuery()
                        .in(OrdItem::getStoreOrderNo, rows.stream().map(OrdSubOrder::getStoreOrderNo).toList())
                        .orderByAsc(OrdItem::getId)).stream()
                .collect(Collectors.groupingBy(OrdItem::getStoreOrderNo, Collectors.mapping(
                        i -> new Line(i.getTitle(), i.getSpec(), i.getQty(), i.getSaleQuantity(), i.getQuantityUnit(),
                                i.getAmount(), Boolean.TRUE.equals(i.getIsGift())),
                        Collectors.toList())));
    }

    private static Purchase purchase(OrdSubOrder o, List<Line> lines) {
        return new Purchase(o.getStoreOrderNo(), o.getStoreNo(), o.getOrderChannel(), o.getStatus(), o.getCurrency(),
                nz(o.getPayAmount()), nz(o.getRefundedMinor()),
                o.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), o.getPaidAt(), lines);
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }
}
