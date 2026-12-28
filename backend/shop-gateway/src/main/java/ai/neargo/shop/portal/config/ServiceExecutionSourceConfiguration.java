package ai.neargo.shop.portal.config;

import ai.neargo.shop.common.BusinessModules;
import ai.neargo.shop.portal.port.RemoteServiceExecutionSourcePort;
import ai.neargo.shop.spi.trade.ServiceExecutionSourcePort;
import ai.neargo.shop.spi.trade.ServiceExecutionSourceInternalApi;
import ai.neargo.shop.svc.InternalBindings;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.ServiceName;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.time.Duration;

/** Default retail has no reverse dependency; only standalone beauty resolves the original source remotely. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(name = BusinessModules.BEAUTY_WEB)
@ConditionalOnMissingClass(BusinessModules.BEAUTY_CORE)
public class ServiceExecutionSourceConfiguration {
    @Bean
    @ConditionalOnMissingBean(ServiceExecutionSourcePort.class)
    ServiceExecutionSourcePort platformRemoteBeautyExecutionSource(InternalHttp http,
            @Value("${shop.services.internal-token:}") String token) {
        return new RemoteServiceExecutionSourcePort(http.client(ServiceName.BEAUTY,
                ServiceExecutionSourceInternalApi.class, Duration.ofSeconds(5)), new InternalBindings(token));
    }
}
