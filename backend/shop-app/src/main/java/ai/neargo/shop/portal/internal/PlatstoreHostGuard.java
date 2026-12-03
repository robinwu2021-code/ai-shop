package ai.neargo.shop.portal.internal;

import ai.neargo.svc.guard.SignedContextGuardFilter;
import ai.neargo.svc.guard.SignedContextVerifier;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile({"api", "ops"})
@ConditionalOnProperty(name = "shop.commerce.mall.host-signing-key")
class PlatstoreHostGuard {
    @Bean
    FilterRegistrationBean<SignedContextGuardFilter> platstoreHostSignatures(
            @Value("${shop.commerce.mall.host-signing-key}") String key,
            @Value("${shop.commerce.mall.gateway-signing-key:}") String outboundKey) {
        if (key.isBlank() || key.equals(outboundKey))
            throw new IllegalArgumentException("platstore requires a distinct host-signing-key");
        String prefix = "/internal/platstore/host/";
        var filter =
                new SignedContextGuardFilter(
                        new SignedContextVerifier(key),
                        "enforce",
                        prefix,
                        path ->
                                path.equals(prefix + "evidence/store")
                                        ? 14 * 1024 * 1024
                                        : 1024 * 1024);
        var registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns(prefix + "*");
        return registration;
    }
}
