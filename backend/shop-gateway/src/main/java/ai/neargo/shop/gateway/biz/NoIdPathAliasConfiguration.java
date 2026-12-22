package ai.neargo.shop.gateway.biz;

import java.io.IOException;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

/** 把 {@link NoIdPathAliasFilter} 挂在安全过滤器链（order -100）之前、访问日志之后。 */
@Configuration(proxyBeanMethods = false)
public class NoIdPathAliasConfiguration {
    static final String TABLE = "gateway/biz-noid-aliases.tsv";
    static final int ORDER = -110;

    @Bean
    NoIdPathAliasFilter noIdPathAliasFilter(JsonMapper json) throws IOException {
        try (var in = new ClassPathResource(TABLE).getInputStream()) {
            return new NoIdPathAliasFilter(NoIdPathAliasFilter.load(in), json);
        }
    }

    @Bean
    FilterRegistrationBean<NoIdPathAliasFilter> noIdPathAliasRegistration(NoIdPathAliasFilter filter) {
        var bean = new FilterRegistrationBean<>(filter);
        bean.setOrder(ORDER);
        bean.addUrlPatterns("/biz/*", "/ops/*", "/mp/*");
        return bean;
    }
}
