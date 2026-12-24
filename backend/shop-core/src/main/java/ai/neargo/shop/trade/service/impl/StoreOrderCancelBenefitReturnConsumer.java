package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

/**
 * 行业先付单没付就取消、到时关单，把占在门店订单号上的活动名额和券放回去（零售-先付单用活动券与整单折扣 §4）。
 *
 * <p>取消事件与取消同一个事务：取消没成就没有事件，不会先放掉。放回在会员营销库自己提交，失败只让事件重投；
 * 两样各自幂等，放过的再放一次不多退。柜台单由 {@link StoreOrderServiceImpl#cancel} 自己放，线上单按付款组号放，都不走这里。
 */
@Component
public class StoreOrderCancelBenefitReturnConsumer implements OutboxConsumer.PayloadConsumer {
    private static final String EVENT_TYPE = "STORE_ORDER_CANCELLED";

    private final SubOrderMapper orders;
    private final OrderBenefitPort benefits;

    public StoreOrderCancelBenefitReturnConsumer(SubOrderMapper orders, OrderBenefitPort benefits) {
        this.orders = orders;
        this.benefits = benefits;
    }

    @Override
    public String handlerId() {
        return "store-order-cancel-benefit-return";
    }

    @Override
    public boolean supports(String type) {
        return EVENT_TYPE.equals(type);
    }

    @Override
    public void consumePayload(String eventNo, String storeOrderNo, String payload) {
        var sub = DataScopeContext.executeWithoutScope(() -> orders.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                .eq(OrdSubOrder::getStoreOrderNo, storeOrderNo).eq(OrdSubOrder::getStatus, OrdSubOrder.CANCELLED)));
        if (sub != null && StoreOrderGate.industryPrepay(sub) && sub.getDiscountAmount() != 0) {
            benefits.release(storeOrderNo);
        }
    }
}
