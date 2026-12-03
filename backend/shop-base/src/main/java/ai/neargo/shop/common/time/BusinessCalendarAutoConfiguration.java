package ai.neargo.shop.common.time;

import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

/** 注册唯一的 {@link BusinessCalendar}；走自动配置，扫描范围窄的应用（如 pay-svc 只扫 ai.neargo.shop.pay）也拿得到 */
@AutoConfiguration
public class BusinessCalendarAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public BusinessCalendar businessCalendar(Environment env) {
        return BusinessCalendar.of(env.getProperty(BusinessCalendar.PROPERTY, BusinessCalendar.DEFAULT_ZONE),
                Clock.systemUTC());
    }
}
