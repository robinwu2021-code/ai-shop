package ai.neargo.shop.support;

import ai.neargo.shop.spi.trade.PricingFundingCapabilities;
import ai.neargo.shop.spi.trade.PricingFundingCapabilities.Family;
import ai.neargo.shop.spi.trade.PricingFundingCapabilities.Scope;
import ai.neargo.shop.spi.trade.PricingFundingCapabilities.Snapshot;
import ai.neargo.shop.spi.trade.PricingFundingCapabilities.Status;

/**
 * 进程内的假 near-pay：券 / 储值的精确定价能力快照。照搬删支付域前内嵌实现的保守口径（原 {@code FundingCapabilityPolicy}）：
 * 只有 MAIN 租户、CORE 来源、CNY 且开关打开才是 SUPPORTED，其余给出对应的「不支持」状态 —— 是一份快照，不抛异常，
 * 下单报价据此冻结能力窗口（餐饮原生场景靠它出报价）。
 */
final class FakeNearPayPricing {

    private FakeNearPayPricing() {}

    static Snapshot inspect(Family family, Scope scope, boolean enabled) {
        Status status;
        if (!"MAIN".equals(scope.tenantNo())) status = Status.TENANT_UNSUPPORTED;
        else if (!"CORE".equals(scope.sourceSystem())
                || !PricingFundingCapabilities.sourceType(family).equals(scope.sourceType())) status = Status.SOURCE_UNSUPPORTED;
        else if (!"CNY".equals(scope.currency())) status = Status.CURRENCY_UNSUPPORTED;
        else if (!enabled) status = Status.DISABLED;
        else status = Status.SUPPORTED;
        return PricingFundingCapabilities.freeze(family, scope, status);
    }
}
