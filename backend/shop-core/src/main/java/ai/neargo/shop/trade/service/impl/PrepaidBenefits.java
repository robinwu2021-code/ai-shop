package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.pricing.PricingUnit;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 先付单交给会员营销算的那一车：报价算价与建单占用用同一份，行序才对得上。 */
final class PrepaidBenefits {
    private PrepaidBenefits() {}

    /**
     * @param units      来源给的收费行；菜价由行业定，不是标价
     * @param categories 货号 → 类目
     * @param feeMinor   附加费合计，自成一行：不打折，也不进券的门槛
     */
    static List<OrderBenefitPort.Line> cart(List<PricingUnit> units, Map<String, String> categories, long feeMinor) {
        var lines = new ArrayList<OrderBenefitPort.Line>();
        for (var unit : units) lines.add(new OrderBenefitPort.Line(unit.goodsNo(), categories.get(unit.skuNo()),
                pieces(unit.quantity()), unit.baseAmount().minor()));
        if (feeMinor > 0) lines.add(new OrderBenefitPort.Line("", null, 1, feeMinor, false, false, true));
        return lines;
    }

    /** 称重的按一件算 */
    private static int pieces(BigDecimal quantity) {
        return quantity.stripTrailingZeros().scale() > 0 ? 1 : quantity.intValueExact();
    }
}
