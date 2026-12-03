package ai.neargo.shop.support;

import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.pay.client.PayBizInternalApi.EntityChannelAccounts;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.ServiceName;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 进程内的假 near-pay：主体渠道账户（{@code /internal/pay/v1/biz/entities/{no}/channel-accounts}）。
 *
 * <p>测试没有 near-pay 进程。这里回答「主体在支付侧还没有支付商户」—— 主体页渠道列表照设计回退本地进件表
 * （{@code MerchantChannelListing}），与删支付域前内嵌形态的表现一致；收款就绪另由 {@link FakeNearPayCollecting} 按本库回答。
 * 其余方法原样走真实 HTTP 客户端（测试里连不上，照常报错），不悄悄替它们编结果。
 */
@Configuration(proxyBeanMethods = false)
public class FakeNearPayBiz {

    @Bean
    @Primary
    public PayBizInternalApi fakeNearPayBizInternalApi(InternalHttp http) {
        PayBizInternalApi real = http.client(ServiceName.PAY, PayBizInternalApi.class, Duration.ofSeconds(5));
        return (PayBizInternalApi) Proxy.newProxyInstance(PayBizInternalApi.class.getClassLoader(),
                new Class<?>[]{PayBizInternalApi.class}, (proxy, method, args) -> {
                    if ("entityChannelAccounts".equals(method.getName())) {
                        return PortResult.ok(new EntityChannelAccounts((String) args[0], null, List.of()));
                    }
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "equals" -> proxy == args[0];
                            case "hashCode" -> System.identityHashCode(proxy);
                            default -> "FakeNearPayBiz";
                        };
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getTargetException();
                    }
                });
    }
}
