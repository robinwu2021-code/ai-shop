package ai.neargo.shop.trade.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.trade.entitlement.entity.OrdEntAuthorization;
import ai.neargo.shop.trade.entitlement.entity.OrdEntSourceDecision;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdChannelAdmissionGuard;
import ai.neargo.shop.trade.entity.OrdChannelFundingHistory;
import ai.neargo.shop.trade.entity.OrdChannelImport;
import ai.neargo.shop.trade.entity.OrdChannelPolicy;
import ai.neargo.shop.trade.entity.OrdChannelPreparation;
import ai.neargo.shop.trade.entity.OrdChannelQuote;
import ai.neargo.shop.trade.entity.OrdExpressPickup;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdInvoiceDataFill;
import ai.neargo.shop.trade.entity.OrdInvoiceRequest;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdPriceQuote;
import ai.neargo.shop.trade.entity.OrdPriceQuoteAllocation;
import ai.neargo.shop.trade.entity.OrdPriceQuoteLine;
import ai.neargo.shop.trade.entity.OrdPricingFundingSource;
import ai.neargo.shop.trade.entity.OrdPricingTemplate;
import ai.neargo.shop.trade.entity.OrdPricingTemplateRevision;
import ai.neargo.shop.trade.entity.OrdStatusLog;
import ai.neargo.shop.trade.entity.OrdStorePricingConfig;
import ai.neargo.shop.trade.entity.OrdStorePricingRevision;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.entity.OrdCartItem;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import java.util.List;

/** trade 域的 Mapper 集合。 */
public final class TradeMappers {

    private TradeMappers() {}

    public interface ChannelPolicyMapper extends TradeTableMapper<OrdChannelPolicy> {}

    public interface ChannelAdmissionGuardMapper extends TradeTableMapper<OrdChannelAdmissionGuard> {}

    public interface ChannelFundingHistoryMapper extends BaseMapper<OrdChannelFundingHistory> {}

    public interface ChannelImportMapper extends TradeTableMapper<OrdChannelImport> {}

    public interface ChannelQuoteMapper extends TradeTableMapper<OrdChannelQuote> {}

    public interface ChannelPreparationMapper extends BaseMapper<OrdChannelPreparation> {}

    public interface IndustryOrderSourceMapper extends TradeTableMapper<OrdIndustryOrderSource> {}

    public interface PricingFundingSourceMapper extends TradeTableMapper<OrdPricingFundingSource> {}

    public interface CartItemMapper extends TradeTableMapper<OrdCartItem> {}

    public interface OrderMapper extends TradeTableMapper<OrdOrder> {}

    public interface SubOrderMapper extends TradeTableMapper<OrdSubOrder> {

        /**
         * 给预约名额的释放<b>打幂等标记</b>：只有影响到 1 行的那次才有资格去减 booked。
         *
         * <p>取消会被重放 —— 超时关闭与用户手动取消可能同时到达，而两条路 都会走释放。少了这道闸，名额被还两次，booked 减成负数， 此后这个时段能卖出比 capacity
         * 更多的单，<b>而且不会有任何报错</b>。
         *
         * <p><b>顺序不能反</b>：先打标记再减。反过来的话，两个并发线程可能 都先减成功、再各自去打标记，标记那一步的互斥就白做了。
         *
         * @return 1 = 这次由你来还；0 = 别人已经还过了，什么都别做
         */
        @Update(
                """
                UPDATE ord_store_order SET appointment_released_at = #{at}, version = version + 1
                WHERE store_order_no = #{subOrderNo} AND deleted = 0
                  AND appointment_slot_no IS NOT NULL AND appointment_released_at IS NULL
                """)
        int markAppointmentReleased(@Param("subOrderNo") String subOrderNo, @Param("at") long at);

        /** 含某类商品、在这段时间付清的单号，按单号升序。线上单的付清时间在合并支付单上 */
        @Select(
                """
                SELECT o.store_order_no FROM ord_store_order o
                LEFT JOIN ord_pay_group g ON g.pay_group_no = o.pay_group_no AND g.deleted = 0
                WHERE o.deleted = 0 AND o.store_order_no > #{after}
                  AND COALESCE(o.paid_at, g.paid_at) >= #{from} AND COALESCE(o.paid_at, g.paid_at) < #{to}
                  AND EXISTS (SELECT 1 FROM ord_item i WHERE i.store_order_no = o.store_order_no
                              AND i.category_type = #{type} AND i.deleted = 0)
                ORDER BY o.store_order_no LIMIT #{limit}
                """)
        List<String> paidWithType(@Param("type") String type, @Param("from") long from, @Param("to") long to,
                @Param("after") String after, @Param("limit") int limit);
    }

    public interface OrderItemMapper extends TradeTableMapper<OrdItem> {}

    public interface InvoiceDataFillMapper extends BaseMapper<OrdInvoiceDataFill> {}

    public interface EntitlementAuthorizationMapper extends TradeTableMapper<OrdEntAuthorization> {}

    public interface EntitlementSourceDecisionMapper extends TradeTableMapper<OrdEntSourceDecision> {}

    public interface StatusLogMapper extends TradeTableMapper<OrdStatusLog> {}

    public interface AfterSaleMapper extends TradeTableMapper<OrdAfterSale> {}

    public interface InvoiceRequestMapper extends BaseMapper<OrdInvoiceRequest> {}

    /** 微信发货信息录入的上报台账（V323）。见 {@link ai.neargo.shop.trade.entity.TrdShippingUpload} */
    public interface ShippingUploadMapper
            extends com.baomidou.mybatisplus.core.mapper.BaseMapper<
                    ai.neargo.shop.trade.entity.TrdShippingUpload> {}

    public interface ExpressPickupMapper extends BaseMapper<OrdExpressPickup> {}

    public interface PriceQuoteMapper extends TradeTableMapper<OrdPriceQuote> {}

    public interface PriceQuoteLineMapper extends TradeTableMapper<OrdPriceQuoteLine> {}

    public interface PriceQuoteAllocationMapper extends TradeTableMapper<OrdPriceQuoteAllocation> {}

    public interface PricingTemplateMapper extends BaseMapper<OrdPricingTemplate> {}

    public interface PricingTemplateRevisionMapper extends BaseMapper<OrdPricingTemplateRevision> {}

    public interface StorePricingConfigMapper extends BaseMapper<OrdStorePricingConfig> {}

    public interface StorePricingRevisionMapper extends BaseMapper<OrdStorePricingRevision> {}
}
