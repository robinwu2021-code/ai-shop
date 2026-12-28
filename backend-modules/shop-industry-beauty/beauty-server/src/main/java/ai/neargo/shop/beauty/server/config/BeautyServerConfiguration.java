package ai.neargo.shop.beauty.server.config;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Business readiness stays closed until real persistence and required authority contracts are verified. */
@Configuration(proxyBeanMethods = false)
public class BeautyServerConfiguration {
    @Bean
    HealthIndicator beautyReadiness() {
        return () -> Health.outOfService().withDetail("reason", "beauty-persistence-and-contracts-pending").build();
    }
}
