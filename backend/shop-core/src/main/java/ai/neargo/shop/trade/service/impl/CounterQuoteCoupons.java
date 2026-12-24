package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.trade.entity.OrdPriceQuote;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteMapper;
import ai.neargo.shop.trade.service.CounterQuoteService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

/**
 * 按报价建的门店订单占的券（TDD-零售柜台服务端算价）：建单时占，取消时在这里退回。
 * 整单退完的退回在 {@link StoreOrderBenefitReturnConsumer}：接退款事件，失败会重投，活动名额一起退。
 */
final class CounterQuoteCoupons {

    private CounterQuoteCoupons() {}

    /**
     * 这张单的柜台报价带券额才去问券的主人，没用券的单不多一次跨库调用。退回幂等，重复调用只生效一次。
     * 要在交易事务之外调：先退券而订单那边回滚，券就白回到顾客手里了。
     */
    static void release(PriceQuoteMapper quotes, OrderBenefitPort benefits, OrdSubOrder order) {
        long held = DataScopeContext.executeWithoutScope(() -> quotes.selectCount(new QueryWrapper<OrdPriceQuote>()
                .eq("tenant_no", order.getTenantNo()).eq("entity_no", order.getEntityNo())
                .eq("store_no", order.getStoreNo()).eq("source_type", CounterQuoteService.SOURCE_TYPE).eq("deleted", 0)
                .eq("retained_ref", order.getStoreOrderNo()).gt("coupon_discount_minor", 0)));
        if (held > 0) benefits.releaseCoupon(order.getStoreOrderNo());
    }
}
