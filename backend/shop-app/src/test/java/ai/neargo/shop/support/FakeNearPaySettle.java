package ai.neargo.shop.support;

import ai.neargo.shop.pay.client.PaySettleInternalApi;
import ai.neargo.shop.pay.client.PortResult;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/** 进程内的假 near-pay：未结事实。测试主体都没在支付侧建过商户，一律回答「没有这个商家」 */
@Configuration(proxyBeanMethods = false)
public class FakeNearPaySettle {

    @Bean
    @Primary
    public PaySettleInternalApi fakePaySettleInternalApi() {
        return req -> PortResult.ok(new PaySettleInternalApi.UnsettledFacts(0, req.entityNos().stream()
                .map(e -> new PaySettleInternalApi.EntityFacts(e, PaySettleInternalApi.NOT_FOUND, List.of(), null,
                        List.of(), List.of())).toList()));
    }
}
