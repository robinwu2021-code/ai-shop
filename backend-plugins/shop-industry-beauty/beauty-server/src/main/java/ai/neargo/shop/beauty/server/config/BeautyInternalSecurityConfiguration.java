package ai.neargo.shop.beauty.server.config;

import ai.neargo.shop.auth.InternalServerSecurity;
import ai.neargo.shop.common.ApiAccessLogFilter;
import java.util.List;
import org.springframework.boot.web.servlet.FilterRegistrationBean;

import ai.neargo.job.api.JobHttpPaths;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;

/** 服务密钥只授予内部入口访问；业务资源可信范围必须由各内部合同另外校验。 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class BeautyInternalSecurityConfiguration {

    @Bean
    FilterRegistrationBean<ApiAccessLogFilter> beautyAccessLogFilter(
            @Value("${shop.obs.access-log:true}") boolean accessLog,
            @Value("${shop.obs.slow-ms:1000}") long slowMs,
            @Value("${shop.obs.exclude:/actuator/**}") List<String> exclude,
            @Value("${shop.services.internal-token:}") String token,
            @Value("${shop.job.internal-token:}") String jobToken) {
        return ApiAccessLogFilter.registration(accessLog, slowMs, exclude, token, jobToken);
    }


    @Bean
    SecurityFilterChain beautyInternalChain(HttpSecurity http,
            @Value("${shop.services.internal-token:}") String token) throws Exception {
        // 任务端点自己验 X-Job-Token
        return InternalServerSecurity.protect("/internal/beauty/**", token)
                .open(JobHttpPaths.DECLARATIONS, JobHttpPaths.RUN)
                .openHealth()
                .build(http);
    }
}
