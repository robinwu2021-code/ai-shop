package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.marketing.PosActivityPort;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.spi.trade.OrderEvents.StoreOrderRefunded;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 柜台单整单退完，把这一单用的券和活动名额退回去（TDD-会员营销通用能力-第三批 §2）。部分退不退。
 *
 * <p>接在退款事件后面，不进退款事务：券和名额在会员营销库，这里失败只让事件重试，退款本身已经提交。
 * 两样退回都幂等，事件重复投递只退一次。
 */
@Component
public class StoreOrderBenefitReturnConsumer implements OutboxConsumer.PayloadConsumer {
    private static final String EVENT_TYPE = "STORE_ORDER_REFUNDED";

    private final SubOrderMapper orders;
    private final PosActivityPort activities;
    private final CouponPort coupons;
    private final PlatformSwitchPort flags;
    private final ObjectMapper json;

    public StoreOrderBenefitReturnConsumer(SubOrderMapper orders, PosActivityPort activities, CouponPort coupons,
            PlatformSwitchPort flags, ObjectMapper json) {
        this.orders = orders;
        this.activities = activities;
        this.coupons = coupons;
        this.flags = flags;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return "store-order-benefit-return";
    }

    @Override
    public boolean supports(String type) {
        return EVENT_TYPE.equals(type);
    }

    @Override
    public void consumePayload(String eventNo, String storeOrderNo, String payload) {
        var event = json.readValue(payload, StoreOrderRefunded.class);
        if (!event.full() || !flags.bool(AfterSaleServiceImpl.FLAG_RETURN_COUPON, true)) {
            return;
        }
        // 钱退完了、单却没转成已退款的（状态转不动，留给人工核对），先不退
        boolean closed = DataScopeContext.executeWithoutScope(() -> orders.exists(Wrappers.<OrdSubOrder>lambdaQuery()
                .eq(OrdSubOrder::getStoreOrderNo, storeOrderNo).eq(OrdSubOrder::getStatus, OrdSubOrder.REFUNDED)));
        if (closed) {
            activities.cancel(storeOrderNo);
            coupons.release(storeOrderNo);
        }
    }
}
