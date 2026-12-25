package ai.neargo.shop.support;

import ai.neargo.shop.spi.entitlement.EntitlementCapabilityPort;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 进程内的假 near-pay：权益能力就绪状态（{@code /internal/pay/entitlement/capabilities}）。
 *
 * <p>测试没有 near-pay 进程，远程实现连不上会把活动页、预置推荐一并打成 500。这里按删支付域前内嵌实现读的同一组开关回答：
 * {@code shop.pay.entitlement.catalog|issue|use.enabled}、{@code shop.pay.paid-card.enabled}，缺省都是关。
 * <b>与真的不一样</b>：near-pay 已经删掉这个接口，现场回 404，预置目录与活动发布会整页 10404
 * （零售-支付已删接口清查.md §2，现在没有页面走到）。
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

    private boolean on(String key) {
        return env.getProperty(key, Boolean.class, false);
    }
}
