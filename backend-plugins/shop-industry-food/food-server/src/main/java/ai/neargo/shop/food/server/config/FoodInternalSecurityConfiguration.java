package ai.neargo.shop.food.server.config;

import ai.neargo.shop.auth.InternalServerSecurity;
import ai.neargo.shop.common.ApiAccessLogFilter;
import ai.neargo.shop.common.InternalFailureAdvice;
import ai.neargo.shop.food.scope.FoodScopeCredentials;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * 两道：共享令牌只说明「是平台内部进程」；令牌之后 {@link FoodScopeVerificationFilter} 验宿主签发的范围凭证，
 * 并核对请求体里的主体 / 门店 / 操作人（TDD-餐饮系统-内部调用签名凭证）。密钥没配或太短时一律拒绝。
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@Import(InternalFailureAdvice.class)
public class FoodInternalSecurityConfiguration {

    @Bean
    FilterRegistrationBean<ApiAccessLogFilter> foodAccessLogFilter(
            @Value("${shop.obs.access-log:true}") boolean accessLog,
            @Value("${shop.obs.slow-ms:1000}") long slowMs,
            @Value("${shop.obs.exclude:/actuator/**}") List<String> exclude,
            @Value("${shop.services.internal-token:}") String token) {
        return ApiAccessLogFilter.registration(accessLog, slowMs, exclude, token, "");
    }

    @Bean
    SecurityFilterChain foodInternalChain(HttpSecurity http,
            @Value("${shop.services.internal-token:}") String token,
            @Value("${shop.food.scope-key:}") String scopeKey,
            @Value("${shop.food.scope-key-previous:}") String previousScopeKey) throws Exception {
        var scopeKeys = new java.util.ArrayList<byte[]>();
        scopeKeys.add(FoodScopeCredentials.key(scopeKey));
        scopeKeys.add(FoodScopeCredentials.key(previousScopeKey));
        // 错误派发要放行，否则控制器之外的 404、500 会变成 401
        return InternalServerSecurity.protect("/internal/food/**", token)
                .openHealth()
                .openErrorDispatch()
                .afterAuthorization(new FoodScopeVerificationFilter(scopeKeys, () -> System.currentTimeMillis() / 1000))
                .build(http);
    }
}
