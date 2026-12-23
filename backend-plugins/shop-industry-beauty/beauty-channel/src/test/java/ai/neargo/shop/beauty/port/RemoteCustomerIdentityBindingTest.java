package ai.neargo.shop.beauty.port;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.beauty.config.BeautyMerchantClientConfiguration;
import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.member.CustomerIdentityInternalApi;
import ai.neargo.shop.spi.member.CustomerIdentityPort;
import ai.neargo.shop.spi.member.CustomerIdentityPort.CounterReferenceQuery;
import ai.neargo.shop.spi.member.CustomerIdentityPort.ResolvedCustomer;
import ai.neargo.shop.spi.security.DelegatedIdentity;
import ai.neargo.shop.spi.security.InternalCall;
import ai.neargo.shop.svc.InternalBindings;
import ai.neargo.shop.svc.InternalHttp;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/** 独立部署时核验账号的远程端口用配置里的内部令牌绑定请求。 */
class RemoteCustomerIdentityBindingTest {
    @Test
    void standaloneMemberAdapterUsesConfiguredBindings() throws Exception {
        var bindings = new InternalBindings("task66-config-test-key");
        var seen = new AtomicReference<InternalCall<?>>();
        var http =
                new InternalHttp(service -> Optional.empty(), "task66-config-test-key") {
                    @Override
                    public <T> T client(String service, Class<T> api, Duration timeout) {
                        return api.cast(
                                Proxy.newProxyInstance(
                                        api.getClassLoader(),
                                        new Class<?>[] {api},
                                        (proxy, method, args) -> {
                                            var call = (InternalCall<?>) args[0];
                                            seen.set(call);
                                            var body =
                                                    (CustomerIdentityInternalApi
                                                                    .CounterReferenceRequest)
                                                            call.request();
                                            return bindings.reply(
                                                    call,
                                                    new CustomerIdentityInternalApi
                                                            .CounterReferenceResolution(
                                                            body,
                                                            new CustomerIdentityPort
                                                                    .ResolvedCustomer("U")));
                                        }));
                    }
                };
        var config = new BeautyMerchantClientConfiguration();
        var factory =
                Arrays.stream(config.getClass().getDeclaredMethods())
                        .filter(method -> method.getName().equals("beautyRemoteCustomerIdentityPort"))
                        .findFirst()
                        .orElseThrow();
        assertThat(factory.getParameterCount())
                .as("actual standalone factory must use configured token")
                .isEqualTo(2);
        factory.setAccessible(true);
        var provider = factory.invoke(config, http, "task66-config-test-key");
        assertThat(provider).isInstanceOf(RemoteCustomerIdentityPort.class);
        var identity = new DelegatedIdentity("MAIN", "MERCHANT", "MCH", "A");
        var context = new EntitlementContext("MAIN", "A", "OP", "a".repeat(64));
        DelegatedIdentityContext.call(
                identity,
                () ->
                        ((CustomerIdentityPort) provider)
                                .resolveCounterReference(context, new CounterReferenceQuery("E", "S", "M")));
        assertThat(seen.get().binding().endpoint()).isEqualTo("CUSTOMER_COUNTER_REFERENCE");
    }
}
