package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.trade.dto.OrderVO;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdPriceQuote;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteMapper;
import ai.neargo.shop.trade.policy.PriceQuoteStatus;
import ai.neargo.shop.trade.service.CounterQuoteService;
import ai.neargo.shop.trade.service.impl.StoreOrderBenefitPricing.Body;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 门店销售单用了哪些优惠、每行实付多少（TDD-收银读端补字段与小修 §2.10）。只读建单时记下的数，不重算；没记的留空。
 */
@Component
public class StoreSaleDiscounts {
    private final PriceQuoteMapper quotes;
    private final PosActivitySaleMapper facts;
    private final ObjectMapper json;

    public StoreSaleDiscounts(PriceQuoteMapper quotes, PosActivitySaleMapper facts, ObjectMapper json) {
        this.quotes = quotes;
        this.facts = facts;
        this.json = json;
    }

    /**
     * 用上的优惠，按算的先后：分摊表说得全就读它（{@link QuotedDiscounts}），说不全的读收银员确认的那张报价的正文。
     * 没有按报价建的单（旧建单、离线补传、以前的单）两处都没记名称，给空表。
     * 正文里没有出资方：门店单只收商家出资的活动与券，人工优惠也是商家让的，所以都是商家。
     */
    public List<OrderVO.DiscountLine> of(OrdSubOrder order) {
        if (order.getDiscountAmount() == null || order.getDiscountAmount() <= 0) return List.of();
        var recorded = QuotedDiscounts.of(facts, order);
        if (!recorded.isEmpty()) return recorded;
        var quote = DataScopeContext.executeWithoutScope(() -> quotes.selectOne(new QueryWrapper<OrdPriceQuote>()
                .eq("tenant_no", order.getTenantNo()).eq("entity_no", order.getEntityNo())
                .eq("store_no", order.getStoreNo()).eq("source_type", CounterQuoteService.SOURCE_TYPE)
                .eq("source_no", order.getClientOrderNo()).eq("status", PriceQuoteStatus.CONSUMED)
                .eq("retained_ref", order.getStoreOrderNo()).eq("deleted", 0)));
        return quote == null ? List.of() : json.readValue(quote.getResultSnapshot(), Body.class).discounts().stream()
                .map(d -> new OrderVO.DiscountLine(d.kind(), d.name(), d.amountMinor(),
                        OrderBenefitPort.Funder.MERCHANT.name())).toList();
    }

    /**
     * 每行实付，与 {@code lines} 一一对应。各行加起来不等于应付（没存过行实付的旧单，库里是 0）就是空，不现算。
     * 只认门店销售单：线上单的行实付还扣了积分，与行金额的差不只是优惠。
     */
    static List<Long> payable(OrdSubOrder order, List<OrdItem> lines) {
        if (!StoreOrderServiceImpl.STORE_SALE.equals(order.getAdmissionKind())) return null;
        if (lines.stream().anyMatch(l -> l.getPaidShareMinor() == null) || order.getPayAmount() == null
                || lines.stream().mapToLong(OrdItem::getPaidShareMinor).sum() != order.getPayAmount()) return null;
        return lines.stream().map(OrdItem::getPaidShareMinor).toList();
    }
}
