package ai.neargo.shop.common.time;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * 启动最早期读 {@code shop.business-zone}：不合法当场失败；装好 {@link BusinessCalendar#current()}；
 * 再补一个 TimeZone 形式的 {@code shop.business-timezone}（如 {@code GMT+08:00}），
 * 因为 {@code @Scheduled(zone=…)} 走 {@code TimeZone.getTimeZone}，认不出 {@code +08:00}。
 */
public class BusinessZoneEnvironment implements EnvironmentPostProcessor, Ordered {

    static final String SOURCE = "businessZone";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment env, SpringApplication application) {
        ZoneOffset zone = BusinessCalendar.parse(env.getProperty(BusinessCalendar.PROPERTY));
        BusinessCalendar.install(new BusinessCalendar(zone, Clock.systemUTC()));
        env.getPropertySources().addLast(new MapPropertySource(SOURCE,
                Map.of(BusinessCalendar.TIMEZONE_PROPERTY, timeZoneId(zone))));
    }

    static String timeZoneId(ZoneOffset zone) {
        return ZoneOffset.UTC.equals(zone) ? "GMT" : "GMT" + zone.getId();
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
