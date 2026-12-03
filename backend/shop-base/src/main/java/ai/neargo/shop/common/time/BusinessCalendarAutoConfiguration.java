package ai.neargo.shop.common.time;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 把 {@link BusinessCalendar#current()}（启动时由 {@link BusinessZoneEnvironment} 按配置装好）注册成 bean。
 * 走自动配置，扫描范围窄的应用（如 pay-svc 只扫 ai.neargo.shop.pay）也拿得到。
 */
@AutoConfiguration
public class BusinessCalendarAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public BusinessCalendar businessCalendar() {
        return BusinessCalendar.current();
    }
}
