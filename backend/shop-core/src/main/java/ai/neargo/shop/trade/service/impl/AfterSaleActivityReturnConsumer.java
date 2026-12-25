package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.spi.trade.OrderEvents.AfterSaleRefunded;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 走售后退款的单整单退完，把活动名额退回去（TDD-会员营销走查后补齐 §2.5），口径同柜台单的 {@link StoreOrderBenefitReturnConsumer}。
 * 券不在这里退：售后退款自己会退，而且要等一次付款里的几家店都退完。
 *
 * <p>几家店一起付的，哪家退完就先退哪家占的名额，不等别家。退回幂等，事件重复投递只退一次。
 */
@Component
public class AfterSaleActivityReturnConsumer implements OutboxConsumer.PayloadConsumer {
    private static final String EVENT_TYPE = "AFTER_SALE_REFUNDED";
    private static final Set<String> CLOSED = Set.of(OrdSubOrder.REFUNDED, OrdSubOrder.CANCELLED);

    private final SubOrderMapper orders;
    private final OrderBenefitPort benefits;
    private final PlatformSwitchPort flags;
    private final ObjectMapper json;

    public AfterSaleActivityReturnConsumer(SubOrderMapper orders, OrderBenefitPort benefits, PlatformSwitchPort flags,
            ObjectMapper json) {
        this.orders = orders;
        this.benefits = benefits;
        this.flags = flags;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return "after-sale-activity-return";
    }

    @Override
    public boolean supports(String type) {
        return EVENT_TYPE.equals(type);
    }

    @Override
    public void consumePayload(String eventNo, String afterSaleNo, String payload) {
        var event = json.readValue(payload, AfterSaleRefunded.class);
        if (!Boolean.TRUE.equals(event.full()) || !flags.bool(AfterSaleServiceImpl.FLAG_RETURN_COUPON, true)) {
            return;
        }
        String storeOrderNo = event.subOrderNo();
        OrdSubOrder order = DataScopeContext.executeWithoutScope(() -> orders.selectOne(
                Wrappers.<OrdSubOrder>lambdaQuery().eq(OrdSubOrder::getStoreOrderNo, storeOrderNo)));
        // 钱退完了、单却没转成已退款的（状态转不动，留给人工核对），先不退
        if (order == null || !OrdSubOrder.REFUNDED.equals(order.getStatus())) {
            return;
        }
        // 先付单、没有合并支付单的门店单，名额记在门店订单号上
        benefits.releaseActivities(storeOrderNo);
        String payGroupNo = order.getPayGroupNo();
        if (payGroupNo == null || payGroupNo.isBlank()) {
            return;
        }
        if (wholeGroupClosed(payGroupNo)) {
            benefits.releaseActivities(payGroupNo);
        } else {
            benefits.releaseActivities(payGroupNo, storeOrderNo);
        }
    }

    private boolean wholeGroupClosed(String payGroupNo) {
        List<OrdSubOrder> siblings = DataScopeContext.executeWithoutScope(() -> orders.selectList(
                Wrappers.<OrdSubOrder>lambdaQuery().eq(OrdSubOrder::getPayGroupNo, payGroupNo)));
        return siblings.stream().allMatch(o -> CLOSED.contains(o.getStatus()));
    }
}
