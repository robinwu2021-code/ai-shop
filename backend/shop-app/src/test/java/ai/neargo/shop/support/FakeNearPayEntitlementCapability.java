package ai.neargo.shop.support;

import ai.neargo.shop.spi.entitlement.EntitlementCapabilityPort;
import ai.neargo.shop.spi.trade.PricingFundingCapabilities;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 进程内的假 near-pay：权益能力就绪状态（{@code /internal/pay/v1/entitlements/capabilities}）。
 *
 * <p>测试没有 near-pay 进程，远程实现连不上会把活动页、预置推荐一并打成 500。这里按删支付域前内嵌实现读的同一组开关回答：
 * {@code shop.pay.entitlement.catalog|issue|use.enabled}、{@code shop.pay.paid-card.enabled}，缺省都是关 ——
 * 与原先测试库里「权益没开」的表现一致。精确定价能力按删支付域前的保守口径给快照（{@link FakeNearPayPricing}）。
 */
@Primary
@Component
public class FakeNearPayEntitlementCapability implements EntitlementCapabilityPort {

    private final Environment env;

    public FakeNearPayEntitlementCapability(Environment env) {
        this.env = env;
    }

    @Override
    public Status status(String tenantNo) {
        return new Status(tenantNo, on("shop.pay.entitlement.catalog.enabled"), on("shop.pay.entitlement.issue.enabled"),
                on("shop.pay.entitlement.use.enabled"), on("shop.pay.paid-card.enabled"));
    }

    @Override
    public PricingFundingCapabilities.Snapshot pricing(PricingFundingCapabilities.Scope scope) {
        return FakeNearPayPricing.inspect(PricingFundingCapabilities.Family.ORDER_COUPON, scope,
                on("shop.pay.entitlement.use.enabled"));
    }

    private boolean on(String key) {
        return env.getProperty(key, Boolean.class, false);
    }
}
