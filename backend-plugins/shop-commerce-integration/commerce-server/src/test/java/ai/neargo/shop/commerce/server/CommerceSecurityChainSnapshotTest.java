package ai.neargo.shop.commerce.server;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.commerce.server.config.CommerceCallbackSecurityConfiguration;
import ai.neargo.shop.commerce.server.config.CommerceInternalSecurityConfiguration;
import ai.neargo.shop.common.RequestLogContext;
import ai.neargo.shop.svc.InternalHttp;

import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.error.ErrorMvcAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

/** 安全链快照：哪些路径放行、哪些要令牌、令牌没配或不对时的状态码。换骨架前后必须逐行相同。 */
class CommerceSecurityChainSnapshotTest {
    private static final String TOKEN = "right-token";
    private static final String HEADER = InternalHttp.TOKEN_HEADER;

    /** 错误派发没放行，所以令牌正确时的 404、500 对外也是 401 —— 现状如此，不在换骨架时改。 */
    @Test
    void configuredTokenGuardsOnlyTheCommercePrefix() throws Exception {
        try (var context = start("--shop.services.internal-token=" + TOKEN)) {
            assertThat(snapshot(context)).isEqualTo("""
                    GET /internal/commerce/probe -> 401
                    GET /internal/commerce/probe [] -> 401
                    GET /internal/commerce/probe [wrong] -> 401
                    GET /internal/commerce/probe [right-token x] -> 401
                    GET /internal/commerce/probe [right-token] -> 200
                    POST /internal/commerce/probe [right-token] -> 200
                    POST /internal/commerce/probe [wrong] -> 401
                    GET /internal/%63ommerce/probe -> 401
                    GET /internal/%63ommerce/probe [right-token] -> 200
                    GET /internal/commerce/missing [right-token] -> 401
                    GET /internal/commerce/boom [right-token] -> 401
                    GET /internal/commerce [right-token] -> 200
                    GET /internal/commercex/probe [right-token] -> 401
                    GET /internal/other/probe [right-token] -> 401
                    GET /internal/job/declarations -> 401
                    POST /internal/job/sample/run -> 401
                    GET /actuator/health -> 200
                    GET /actuator/health/liveness -> 200
                    GET /actuator/health/readiness -> 200
                    POST /actuator/health -> 200
                    GET /actuator/health/db [right-token] -> 401
                    GET /actuator/info [right-token] -> 401
                    POST /callback/commerce/A/B -> 401
                    GET /biz/probe [right-token] -> 401
                    GET /error [right-token] -> 401
                    GET / [right-token] -> 401
                    """);
            assertThat(filters(context)).isEqualTo("[[DisableEncodeUrlFilter, WebAsyncManagerIntegrationFilter, SecurityContextHolderFilter, HeaderWriterFilter, SecurityContextHolderAwareRequestFilter, AnonymousAuthenticationFilter, SessionManagementFilter, ExceptionTranslationFilter, AuthorizationFilter]]");
        }
    }

    @Test
    void missingOrBlankTokenConfigurationRefusesEveryInternalCall() throws Exception {
        for (var property : List.of(
                "--unrelated=1", "--shop.services.internal-token=", "--shop.services.internal-token=   ")) {
            try (var context = start(property)) {
                assertThat(new Chain(port(context))
                        .call("GET", "/internal/commerce/probe")
                        .call("GET", "/internal/commerce/probe", HEADER, "")
                        .call("GET", "/internal/commerce/probe", HEADER, "   ")
                        .call("GET", "/internal/commerce/probe", HEADER, TOKEN)
                        .call("GET", "/actuator/health")
                        .lines.toString()).as(property).isEqualTo("""
                        GET /internal/commerce/probe -> 401
                        GET /internal/commerce/probe [] -> 401
                        GET /internal/commerce/probe [   ] -> 401
                        GET /internal/commerce/probe [right-token] -> 401
                        GET /actuator/health -> 200
                        """);
            }
        }
    }

    @Test
    void enabledCallbacksOpenOnlyTheTwoSegmentPost() throws Exception {
        try (var context = start("--shop.services.internal-token=" + TOKEN, "--shop.commerce.callbacks.enabled=true")) {
            assertThat(new Chain(port(context))
                    .call("POST", "/callback/commerce/A/B")
                    .call("GET", "/callback/commerce/A/B")
                    .call("POST", "/callback/commerce/A")
                    .call("POST", "/callback/commerce/A/B/C")
                    .call("POST", "/internal/commerce/probe")
                    .lines.toString()).isEqualTo("""
                    POST /callback/commerce/A/B -> 200
                    GET /callback/commerce/A/B -> 401
                    POST /callback/commerce/A -> 401
                    POST /callback/commerce/A/B/C -> 401
                    POST /internal/commerce/probe -> 401
                    """);
        }
    }

    /** 访问日志排在安全链之前：被拒的请求也有请求号，健康检查按配置排除。 */
    @Test
    void accessLogCoversRejectedRequestsAndSkipsHealthChecks() throws Exception {
        try (var context = start("--shop.services.internal-token=" + TOKEN)) {
            var chain = new Chain(port(context));
            assertThat(chain.requestId("/internal/commerce/probe")).matches("[0-9a-f]{32}");
            assertThat(chain.requestId("/biz/probe")).matches("[0-9a-f]{32}");
            assertThat(chain.requestId("/actuator/health")).isNull();
        }
    }

    private static String snapshot(ConfigurableApplicationContext context) throws Exception {
        return new Chain(port(context))
                .call("GET", "/internal/commerce/probe")
                .call("GET", "/internal/commerce/probe", HEADER, "")
                .call("GET", "/internal/commerce/probe", HEADER, "wrong")
                .call("GET", "/internal/commerce/probe", HEADER, TOKEN + " x")
                .call("GET", "/internal/commerce/probe", HEADER, TOKEN)
                .call("POST", "/internal/commerce/probe", HEADER, TOKEN)
                .call("POST", "/internal/commerce/probe", HEADER, "wrong")
                .call("GET", "/internal/%63ommerce/probe")
                .call("GET", "/internal/%63ommerce/probe", HEADER, TOKEN)
                .call("GET", "/internal/commerce/missing", HEADER, TOKEN)
                .call("GET", "/internal/commerce/boom", HEADER, TOKEN)
                .call("GET", "/internal/commerce", HEADER, TOKEN)
                .call("GET", "/internal/commercex/probe", HEADER, TOKEN)
                .call("GET", "/internal/other/probe", HEADER, TOKEN)
                .call("GET", "/internal/job/declarations")
                .call("POST", "/internal/job/sample/run")
                .call("GET", "/actuator/health")
                .call("GET", "/actuator/health/liveness")
                .call("GET", "/actuator/health/readiness")
                .call("POST", "/actuator/health")
                .call("GET", "/actuator/health/db", HEADER, TOKEN)
                .call("GET", "/actuator/info", HEADER, TOKEN)
                .call("POST", "/callback/commerce/A/B")
                .call("GET", "/biz/probe", HEADER, TOKEN)
                .call("GET", "/error", HEADER, TOKEN)
                .call("GET", "/", HEADER, TOKEN)
                .lines.toString();
    }

    private static String filters(ConfigurableApplicationContext context) {
        return context.getBean(FilterChainProxy.class).getFilterChains().stream()
                .map(chain -> chain.getFilters().stream()
                        .map(filter -> filter.getClass().getSimpleName())
                        .toList().toString())
                .toList().toString();
    }

    private static ConfigurableApplicationContext start(String... properties) {
        var args = new String[properties.length + 2];
        args[0] = "--server.port=0";
        args[1] = "--server.address=127.0.0.1";
        System.arraycopy(properties, 0, args, 2, properties.length);
        return new SpringApplicationBuilder(Host.class).web(WebApplicationType.SERVLET).run(args);
    }

    private static int port(ConfigurableApplicationContext context) {
        return ((WebServerApplicationContext) context).getWebServer().getPort();
    }

    /** 逐条请求打真实端口：错误状态要经过容器的错误派发，MockMvc 看不到那一段。 */
    private static final class Chain {
        private final StringBuilder lines = new StringBuilder();
        private final HttpClient client = HttpClient.newHttpClient();
        private final int port;

        Chain(int port) {
            this.port = port;
        }

        String requestId(String path) throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).build();
            return client.send(request, HttpResponse.BodyHandlers.discarding())
                    .headers().firstValue(RequestLogContext.REQUEST_ID_HEADER).orElse(null);
        }

        Chain call(String method, String path, String... headers) throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .method(method, "GET".equals(method)
                            ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString("{}"));
            if (headers.length > 0) request.headers(headers);
            var response = client.send(request.build(), HttpResponse.BodyHandlers.discarding());
            lines.append(method).append(' ').append(path);
            for (int i = 1; i < headers.length; i += 2) lines.append(" [").append(headers[i]).append(']');
            lines.append(" -> ").append(response.statusCode()).append('\n');
            return this;
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({PropertyPlaceholderAutoConfiguration.class, TomcatServletWebServerAutoConfiguration.class,
            DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class, ErrorMvcAutoConfiguration.class,
            SecurityFilterAutoConfiguration.class})
    @Import({CommerceInternalSecurityConfiguration.class, CommerceCallbackSecurityConfiguration.class, Probe.class})
    static class Host { }

    @RestController
    static class Probe {
        @RequestMapping({"/internal/{service}/probe", "/internal/commerce", "/internal/job/declarations",
                "/internal/job/{handler}/run", "/actuator/health", "/actuator/health/{part}", "/actuator/info",
                "/callback/commerce/**", "/biz/probe", "/"})
        String ok() {
            return "ok";
        }

        @RequestMapping("/internal/{service}/boom")
        String boom() {
            throw new IllegalStateException("synthetic");
        }
    }
}
