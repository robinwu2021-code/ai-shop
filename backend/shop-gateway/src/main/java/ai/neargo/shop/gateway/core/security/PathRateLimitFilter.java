package ai.neargo.shop.gateway.core.security;

import ai.neargo.shop.auth.ClientMeta;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.ratelimit.RateLimiter;
import ai.neargo.shop.common.ratelimit.RateRule;
import ai.neargo.shop.gateway.core.config.GatewayProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.server.PathContainer;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * 按路径、按客户端 IP 限流（TDD-免登录查询按IP限流），给不用登录就能查的接口用。超限回 10429，与别处同一个码、同一句文案。
 *
 * <p>IP 只经 {@link ClientMeta}。认不出外面的客户端时（结果是本机或私网地址）放行并留日志：
 * 那时所有人都是反代的同一个地址，照样计数会把全部顾客一起挡住。
 *
 * <p>地址按 Spring MVC 选处理方法的同一套路径模式比，{@code %6c} 这类编码绕不过去；不分方法，
 * 因为 {@code HEAD} 也会执行 {@code GET} 的处理方法。
 *
 * <p>装在 CORS 之后：被拒的应答带得上跨域头，预检请求不计数。不做成 Spring bean，由 {@link PathRateLimits} 逐条链新建。
 */
public class PathRateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(PathRateLimitFilter.class);
    private static final RateRule UNIDENTIFIED_LOG = RateRule.of("path-ip-unidentified", Duration.ofMinutes(10), 1);

    private record Limit(PathPattern path, RateRule rule) {
    }

    private final List<Limit> limits;
    private final RateLimiter limiter;
    private final GatewayErrorWriter errors;

    public PathRateLimitFilter(List<GatewayProperties.Rule> rules, RateLimiter limiter, GatewayErrorWriter errors) {
        this.limits = rules.stream().map(rule -> new Limit(PathPatternParser.defaultInstance.parse(rule.path()),
                RateRule.of(rule.path(), rule.window(), rule.limit()))).toList();
        this.limiter = limiter;
        this.errors = errors;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse resp, FilterChain chain)
            throws ServletException, IOException {
        PathContainer path = ServletRequestPathUtils.parse(req).pathWithinApplication();
        for (Limit limit : limits) {
            if (limit.path().matches(path) && !admitted(limit.rule(), ClientMeta.clientIp(req))) {
                errors.write(req, resp, BizException.of(ErrorCode.TOO_MANY_REQUESTS));
                return;
            }
        }
        chain.doFilter(req, resp);
    }

    private boolean admitted(RateRule rule, String ip) {
        if (ClientMeta.isInternalAddress(ip)) {
            if (limiter.tryAcquire("path:ip:unidentified", UNIDENTIFIED_LOG).allowed()) {
                log.warn("gateway.rate_limit_skipped path={} ip={} reason=client_ip_unidentified", rule.name(), ip);
            }
            return true;
        }
        String key = "path:ip:" + rule.name() + ":" + ip;
        if (limiter.tryAcquire(key, rule).allowed()) {
            return true;
        }
        // 一个时间窗只记一行；每次被拒的请求在访问日志里都有业务码
        if (limiter.tryAcquire(key + ":log", RateRule.of(rule.name(), rule.window(), 1)).allowed()) {
            log.warn("gateway.rate_limited path={} ip={} limit={} window={}", rule.name(), ip, rule.limit(),
                    rule.window());
        }
        return false;
    }
}
