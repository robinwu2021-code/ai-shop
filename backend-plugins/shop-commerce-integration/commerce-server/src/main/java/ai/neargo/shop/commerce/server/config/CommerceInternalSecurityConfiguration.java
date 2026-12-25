package ai.neargo.shop.commerce.server.config;

import ai.neargo.shop.auth.InternalServerSecurity;
import ai.neargo.shop.common.ApiAccessLogFilter;
import ai.neargo.shop.observability.OperationLogAdvisor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;

import java.util.List;

/** 服务密钥只授予内部入口访问；业务资源可信范围必须由各内部合同另外校验。 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@Import(OperationLogAdvisor.class)
public class CommerceInternalSecurityConfiguration {

    @Bean
    FilterRegistrationBean<ApiAccessLogFilter> commerceAccessLogFilter(
            @Value("${shop.obs.access-log:true}") boolean accessLog,
            @Value("${shop.obs.slow-ms:1000}") long slowMs,
            @Value("${shop.obs.exclude:/actuator/**}") List<String> exclude,
            @Value("${shop.services.internal-token:}") String token) {
        return ApiAccessLogFilter.registration(accessLog, slowMs, exclude, token, "");
    }

    @Bean
    SecurityFilterChain commerceInternalChain(
            HttpSecurity http, @Value("${shop.services.internal-token:}") String token)
            throws Exception {
        return InternalServerSecurity.protect("/internal/commerce/**", token)
                .openHealth()
                .build(http);
    }
}
