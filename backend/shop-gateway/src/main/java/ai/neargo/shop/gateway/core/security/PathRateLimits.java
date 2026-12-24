package ai.neargo.shop.gateway.core.security;

import ai.neargo.shop.common.ratelimit.RateLimiter;
import ai.neargo.shop.gateway.core.config.GatewayProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.web.filter.CorsFilter;
import tools.jackson.databind.ObjectMapper;

/** 把 {@link PathRateLimitFilter} 装进各条认证链；关掉或没有规则时一条链都不多东西。 */
public class PathRateLimits {

    private final GatewayProperties properties;
    private final ObjectProvider<RateLimiter> limiter;
    private final ObjectProvider<ObjectMapper> json;

    public PathRateLimits(GatewayProperties properties, ObjectProvider<RateLimiter> limiter,
                          ObjectProvider<ObjectMapper> json) {
        this.properties = properties;
        this.limiter = limiter;
        this.json = json;
    }

    void install(HttpSecurity http) {
        GatewayProperties.RateLimit config = properties.getRateLimit();
        if (config.isEnabled() && !config.getRules().isEmpty()) {
            http.addFilterAfter(new PathRateLimitFilter(config.getRules(), limiter.getObject(),
                    new GatewayErrorWriter(json.getObject())), CorsFilter.class);
        }
    }
}
