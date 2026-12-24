package ai.neargo.shop.trade.order.transition.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.order.transition.Aggregate;
import ai.neargo.shop.trade.order.transition.StatusStore;

import ai.neargo.shop.trade.policy.ManagedServiceCompletionPolicy;

import java.time.LocalDateTime;

/**
 * {@link StatusStore} 的库实现。
 *
 * <p><b>读写都解除数据域</b>：B 端会话的数据域维度与订单表登记的不一致时，拦截器会拼 {@code 1=0} ——
 * 读返回 null（被当成「单不存在」）、写影响 0 行（被当成「并发冲突」），而且不报错。
 * 归属在调用方加载上下文时判过（{@code authorized}），这里只管状态列。
 */
public class MybatisStatusStore implements StatusStore {

    private final StatusCasMapper mapper;
    private final ManagedServiceCompletionPolicy managedCompletion;

    public MybatisStatusStore(StatusCasMapper mapper) {
        this.mapper = mapper;
        this.managedCompletion = new ManagedServiceCompletionPolicy(mapper);
    }

    @Override
    public String load(Aggregate aggregate, String no) {
        return DataScopeContext.executeWithoutScope(() -> switch (aggregate) {
            case PAYMENT -> mapper.paymentStatus(no);
            case ORDER -> mapper.orderStatus(no);
            case SHIPMENT -> throw noShipmentRow();
            case AFTER_SALE -> mapper.afterSaleStatus(no);
        });
    }

    @Override
    public boolean cas(Aggregate aggregate, String no, String from, String to) {
        if (aggregate == Aggregate.ORDER) {
            managedCompletion.requireAllowed(no, to);
        }
        LocalDateTime now = LocalDateTime.now();
        int rows = DataScopeContext.executeWithoutScope(() -> switch (aggregate) {
            case PAYMENT -> mapper.casPayment(no, from, to, now);
            case ORDER -> mapper.casOrder(no, from, to, now);
            case SHIPMENT -> throw noShipmentRow();
            case AFTER_SALE -> mapper.casAfterSale(no, from, to, now);
        });
        return rows == 1;
    }

    /** 发货只记流水，没有状态行（TDD-快递发货改写运单 §1.1） */
    private static IllegalStateException noShipmentRow() {
        return new IllegalStateException("SHIPMENT_HAS_NO_STATUS_ROW");
    }
}
