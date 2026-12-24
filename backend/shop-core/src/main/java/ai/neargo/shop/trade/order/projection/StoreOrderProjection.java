package ai.neargo.shop.trade.order.projection;

import ai.neargo.shop.trade.order.mapper.StoreOrderProjectionMapper;
import ai.neargo.common.data.scope.DataScopeContext;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 门店订单投影列的刷新入口（订单改造 D2 的双写）。写合并支付单付款字段、门店订单状态或退款合计的地方，写完调一下；
 * 漏调的由 {@link StoreOrderProjectionJob} 每分钟兜底。K2 落帐服务接手后改为同一事务里算。
 */
@Component
public class StoreOrderProjection {

    private final StoreOrderProjectionMapper mapper;
    /** 只装订单库的切片测试里没有 */
    @Autowired(required = false)
    private DineBatchPayStates dineBatches;

    public StoreOrderProjection(StoreOrderProjectionMapper mapper) {
        this.mapper = mapper;
    }

    /** 结帐单付清时，它收的那几次点菜在提交后再看收清没有 */
    public void storeOrder(String storeOrderNo) {
        if (storeOrderNo == null) return;
        DataScopeContext.executeWithoutScope(() -> {
            mapper.refreshStoreOrder(storeOrderNo);
            if (dineBatches != null && mapper.isPaidBill(storeOrderNo)) dineBatches.afterBillPaid(storeOrderNo);
            return null;
        });
    }

    public void payGroup(String payGroupNo) {
        if (payGroupNo != null) DataScopeContext.executeWithoutScope(() -> mapper.refreshPayGroup(payGroupNo));
    }
}
