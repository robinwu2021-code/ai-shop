package ai.neargo.shop.printbridge;

import ai.neargo.shop.common.ApiResult;
import ai.neargo.shop.print.api.*;

import jakarta.servlet.*;
import jakarta.servlet.http.*;

import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public final class PrintAgentAuthenticationFilter extends OncePerRequestFilter {
    private static final String HTTPS_REQUIRED = "print.agentHttpsRequired";
    private static final String UNAUTHORIZED = "print.agentUnauthorized";

    private final PrintAgentAuthenticationService authentication;
    private final ObjectMapper json;
    private final boolean requireHttps;
    private final List<IpAddressMatcher> trustedProxies;

    /** @param trusted 可信内网网关的 IP 或网段；空＝谁写的协议头都不认 */
    public PrintAgentAuthenticationFilter(
            PrintAgentAuthenticationService a, ObjectMapper j, boolean secure, List<String> trusted) {
        authentication = a;
        json = j;
        requireHttps = secure;
        trustedProxies = trusted.stream().map(IpAddressMatcher::new).toList();
    }

    /**
     * 请求本身是 HTTPS，或可信网关说外面那段是。只在这里认协议头，不给整个应用开 forward-headers。
     * 头要正好一个：可信网关是覆盖写入的，多出来的说明有人把外面带来的也传了进来。
     */
    private boolean https(HttpServletRequest request) {
        return request.isSecure()
                || trustedProxies.stream().anyMatch(p -> p.matches(request.getRemoteAddr()))
                        && Collections.list(request.getHeaders("X-Forwarded-Proto"))
                                .equals(List.of("https"));
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getServletPath().startsWith("/device/print/v1/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            if (requireHttps && !https(request))
                throw new PrintFailure(HTTPS_REQUIRED);
            String path = request.getServletPath();
            if (path.equals("/device/print/v1/pair")) {
                chain.doFilter(request, response);
                return;
            }
            String header = request.getHeader("Authorization");
            if (header == null || !header.startsWith("Bearer "))
                throw new PrintFailure(UNAUTHORIZED);
            AgentRequestPurpose purpose =
                    path.endsWith("/result")
                            ? AgentRequestPurpose.REPORT_RESULT
                            : path.endsWith("/sessions")
                                    ? AgentRequestPurpose.OPEN_SESSION
                                    : path.endsWith("/claims")
                                            ? AgentRequestPurpose.CLAIM
                                            : path.endsWith("/heartbeat")
                                                    ? AgentRequestPurpose.HEARTBEAT
                                                    : AgentRequestPurpose.READ_ATTEMPT;
            var identity =
                    authentication.authenticate(
                            new OpaqueAgentCredential(header.substring(7)), purpose);
            request.setAttribute("printAgentIdentity", identity);
            chain.doFilter(request, response);
        } catch (PrintFailure failure) {
            response.setStatus(401);
            response.setContentType("application/json");
            response.setHeader("Cache-Control", "no-store");
            // 只分两种：没走 HTTPS 是网关的事，代理该等着重试；其余一律算凭证失效，不说细节
            String key = HTTPS_REQUIRED.equals(failure.key()) ? HTTPS_REQUIRED : UNAUTHORIZED;
            response.getWriter()
                    .write(
                            json.writeValueAsString(
                                    new ApiResult<>(
                                            10401, "Agent authentication required", Map.of("key", key))));
        }
    }
}
