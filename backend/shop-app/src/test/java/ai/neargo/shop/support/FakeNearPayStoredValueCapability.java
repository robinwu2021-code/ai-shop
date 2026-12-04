package ai.neargo.shop.support;

import ai.neargo.shop.spi.storedvalue.StoredValueCapabilityPort;
import ai.neargo.shop.spi.trade.PricingFundingCapabilities;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 进程内的假 near-pay：储值能力就绪状态。同 {@link FakeNearPayEntitlementCapability}：按删支付域前读的开关
 * {@code shop.pay.stored-value.enabled} 回答（缺省关），精确定价能力按删支付域前的保守口径给快照（{@link FakeNearPayPricing}）。
 */
@Primary
@Component
public class FakeNearPayStoredValueCapability implements StoredValueCapabilityPort {

    private final Environment env;

    public FakeNearPayStoredValueCapability(Environment env) {
        this.env = env;
    }

    @Override
    public Status status(String tenantNo) {
        boolean on = env.getProperty("shop.pay.stored-value.enabled", Boolean.class, false);
        return new Status(tenantNo, on, on);
    }

    @Override
    public PricingFundingCapabilities.Snapshot pricing(PricingFundingCapabilities.Scope scope) {
        return FakeNearPayPricing.inspect(PricingFundingCapabilities.Family.STORED_VALUE, scope,
                env.getProperty("shop.pay.stored-value.enabled", Boolean.class, false)
                        && env.getProperty("shop.pay.entitlement.use.enabled", Boolean.class, false));
    }
}
