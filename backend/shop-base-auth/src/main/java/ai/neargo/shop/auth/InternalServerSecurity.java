package ai.neargo.shop.auth;

import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalTokens;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

/**
 * 独立服务（餐饮、美业、商城接入）共用的安全链：一个内部前缀要服务令牌，点名的路径放行，其余一律拒绝。
 *
 * <p>令牌只说明「调用方是平台内部进程」；业务资源的可信范围由各内部合同另外校验，
 * 需要在令牌之后再验一道的服务用 {@link #afterAuthorization} 挂上自己的过滤器。
 *
 * <p>没有「不校验」这个选项：令牌没配或为空时，内部前缀全部 401。
 */
public final class InternalServerSecurity {
    private static final Pattern PREFIX = Pattern.compile("/internal/[a-z][a-z-]*/\\*\\*");

    private final String prefix;
    private final String token;
    private final List<String> open = new ArrayList<>();
    private final List<Filter> afterAuthorization = new ArrayList<>();
    private boolean errorDispatchOpen;

    private InternalServerSecurity(String prefix, String token) {
        if (!PREFIX.matcher(prefix).matches()) {
            throw new IllegalArgumentException("内部前缀只能是 /internal/<服务>/**：" + prefix);
        }
        this.prefix = prefix;
        this.token = token;
    }

    /**
     * @param prefix 要令牌的路径，形如 {@code /internal/food/**}
     * @param token  期望的服务令牌（{@code shop.services.internal-token}）
     */
    public static InternalServerSecurity protect(String prefix, String token) {
        return new InternalServerSecurity(prefix, token);
    }

    /** 健康检查三个固定地址不要令牌。 */
    public InternalServerSecurity openHealth() {
        return open("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness");
    }

    /** 逐条点名不要令牌的路径。不收通配符：放行面必须能一眼数清。 */
    public InternalServerSecurity open(String... paths) {
        for (String path : paths) {
            if (path.contains("*")) {
                throw new IllegalArgumentException("放行路径不能带通配符：" + path);
            }
            open.add(path);
        }
        return this;
    }

    /**
     * 放行容器的错误派发，让 404、500 原样返回。不开时，请求即使带对了令牌，
     * 控制器之外产生的错误状态对外也会变成 401。只影响错误页，不放行任何业务路径。
     */
    public InternalServerSecurity openErrorDispatch() {
        errorDispatchOpen = true;
        return this;
    }

    /** 令牌通过之后、进控制器之前再过一道，例如餐饮的范围凭证。 */
    public InternalServerSecurity afterAuthorization(Filter filter) {
        afterAuthorization.add(filter);
        return this;
    }

    public SecurityFilterChain build(HttpSecurity http) throws Exception {
        http.csrf(csrf -> csrf.disable())
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .formLogin(login -> login.disable())
                .httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(
                        (request, response, failure) -> response.sendError(401)))
                .authorizeHttpRequests(auth -> {
                    if (errorDispatchOpen) {
                        auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll();
                    }
                    // 内部前缀排在放行名单之前：名单里误写了前缀下的路径，也仍然要令牌
                    auth.requestMatchers(prefix).access((authentication, context) -> new AuthorizationDecision(
                            InternalTokens.matches(token, context.getRequest().getHeader(InternalHttp.TOKEN_HEADER))));
                    if (!open.isEmpty()) {
                        auth.requestMatchers(open.toArray(String[]::new)).permitAll();
                    }
                    auth.anyRequest().denyAll();
                });
        for (Filter filter : afterAuthorization) {
            http.addFilterAfter(filter, AuthorizationFilter.class);
        }
        return http.build();
    }
}
