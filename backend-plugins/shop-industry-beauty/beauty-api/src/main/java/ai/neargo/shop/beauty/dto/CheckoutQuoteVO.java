package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Discount;
import java.util.List;

/**
 * 收款前的试算（TDD-美业优惠券与改价 §2.3）：只读，不建单、不占优惠；金额全部是零售算的。
 *
 * @param goodsMinor 优惠前合计，服务加商品
 * @param totalMinor 应收；送审时作为 {@code expectedTotalMinor} 带回
 * @param benefitEnabled 门店开没开「结账可用优惠与改价」；没开时带着选择来试算会被拒
 */
public record CheckoutQuoteVO(String currency, long goodsMinor, long totalMinor, List<Discount> discounts,
        boolean benefitEnabled) {
    public CheckoutQuoteVO {
        discounts = List.copyOf(discounts);
    }
}
