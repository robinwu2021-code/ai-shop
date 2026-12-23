package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.trade.dto.OrderVO;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper.RecordedDiscount;
import ai.neargo.shop.trade.policy.PriceQuoteAllocationCodes.Kind;
import java.util.List;

/**
 * 一张单用了哪些优惠、叫什么、各减多少、谁出钱，只读分摊表（TDD-试算与报价统一 §6.11）。门店单与线上单共用。
 */
final class QuotedDiscounts {
    private static final int NAME_MAX = 128;
    private static final int REASON_MAX = 255;

    private QuotedDiscounts() {}

    /** 写进 {@code benefit_name} 的名称；没有或放不下的不写，读的时候整单走原来的读法 */
    static String name(String text) {
        return fit(text, NAME_MAX);
    }

    /** 写进 {@code reason} 的人工优惠原因，同上 */
    static String reason(String text) {
        return fit(text, REASON_MAX);
    }

    private static String fit(String text, int max) {
        return text == null || text.isBlank() || text.length() > max ? null : text;
    }

    /**
     * 按算的先后。每一条都说得出叫什么、合计等于订单优惠才给；否则给空表，由调用方走原来的读法，不拼半份。
     * 人工优惠也要有原因：以前几项合成一条、不带原因，与现在没填原因的一条从数据上分不开。
     */
    static List<OrderVO.DiscountLine> of(PosActivitySaleMapper facts, OrdSubOrder order) {
        if (order.getDiscountAmount() == null || order.getDiscountAmount() <= 0) return List.of();
        var recorded = DataScopeContext.executeWithoutScope(() -> facts.recordedDiscounts(
                order.getTenantNo() == null ? StoreOrderServiceImpl.TENANT : order.getTenantNo(), order.getStoreOrderNo()));
        boolean complete = recorded.stream().allMatch(d -> label(d) != null)
                && recorded.stream().mapToLong(RecordedDiscount::amountMinor).sum() == order.getDiscountAmount();
        return !complete ? List.of() : recorded.stream()
                .map(d -> new OrderVO.DiscountLine(d.kind(), label(d), d.amountMinor(), d.owner())).toList();
    }

    private static String label(RecordedDiscount discount) {
        return Kind.MANUAL.equals(discount.kind()) ? discount.reason() : discount.name();
    }
}
