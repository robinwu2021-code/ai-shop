package ai.neargo.shop.trade.order.projection;

import ai.neargo.shop.trade.order.mapper.StoreOrderProjectionMapper;
import ai.neargo.common.data.scope.DataScopeContext;

import org.springframework.stereotype.Component;

/**
 * 门店订单投影列的刷新入口（订单改造 D2 的双写）。写合并支付单付款字段、门店订单状态或退款合计的地方，写完调一下；
 * 漏调的由 {@link StoreOrderProjectionJob} 每分钟兜底。K2 落帐服务接手后改为同一事务里算。
 */
@Component
public class StoreOrderProjection {

    private final StoreOrderProjectionMapper mapper;

    public StoreOrderProjection(StoreOrderProjectionMapper mapper) {
        this.mapper = mapper;
    }

    /** 堂食结帐单付清时，它收的那几次点菜一起记为已付 */
    public void storeOrder(String storeOrderNo) {
        if (storeOrderNo == null) return;
        DataScopeContext.executeWithoutScope(() -> {
            mapper.refreshStoreOrder(storeOrderNo);
            if (mapper.isPaidDineBill(storeOrderNo)) mapper.unpaidBatchesOf(storeOrderNo).forEach(mapper::markPaid);
            return null;
        });
    }

    public void payGroup(String payGroupNo) {
        if (payGroupNo != null) DataScopeContext.executeWithoutScope(() -> mapper.refreshPayGroup(payGroupNo));
    }
}
