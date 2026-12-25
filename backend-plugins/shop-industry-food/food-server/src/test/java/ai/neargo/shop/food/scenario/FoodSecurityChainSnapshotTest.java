package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.food.server.config.FoodInternalSecurityConfiguration;
import ai.neargo.shop.food.scope.FoodScopeCredentials;
import ai.neargo.shop.svc.InternalHttp;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import ai.neargo.shop.food.server.config.FoodScopeVerificationFilter;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

/** 安全链快照：哪些路径放行、哪些要令牌、令牌没配或不对时的状态码。换骨架前后必须逐行相同。 */
class FoodSecurityChainSnapshotTest {
    private static final String TOKEN = "right-token";
    private static final String KEY = "synthetic-scope-key-0123456789-0123456789";
    private static final String HEADER = InternalHttp.TOKEN_HEADER;

    /** 错误派发没放行，所以令牌正确时的 404、500 对外也是 401 —— 现状如此，不在换骨架时改。 */
    @ParameterizedTest
    @ValueSource(classes = Host.class)
    void configuredTokenGuardsOnlyTheFoodPrefix(Class<?> host) throws Exception {
        try (var context = start(host, "--shop.services.internal-token=" + TOKEN, "--shop.food.scope-key=" + KEY)) {
            assertThat(snapshot(context)).isEqualTo("""
                    GET /internal/food/probe -> 401
                    GET /internal/food/probe [] -> 401
                    GET /internal/food/probe [wrong] -> 401
                    GET /internal/food/probe [right-token x] -> 401
                    GET /internal/food/probe [right-token] -> 401
                    POST /internal/food/probe [right-token] -> 401
                    POST /internal/food/probe [wrong] -> 401
                    GET /internal/%66ood/probe -> 401
                    GET /internal/%66ood/probe [right-token] -> 401
                    GET /internal/food/missing [right-token] -> 401
                    GET /internal/food/boom [right-token] -> 401
                    GET /internal/food [right-token] -> 401
                    GET /internal/foodx/probe [right-token] -> 401
                    GET /internal/other/probe [right-token] -> 401
                    GET /internal/job/declarations -> 401
                    POST /internal/job/sample/run -> 401
                    GET /actuator/health -> 200
                    GET /actuator/health/liveness -> 200
                    GET /actuator/health/readiness -> 200
                    POST /actuator/health -> 200
                    GET /actuator/health/db [right-token] -> 401
                    GET /actuator/info [right-token] -> 401
                    GET /biz/probe [right-token] -> 401
                    GET /error [right-token] -> 401
                    GET / [right-token] -> 401
                    GET /internal/food/probe [signed SYSTEM] -> 200
                    POST /internal/food/probe [signed SYSTEM] -> 200
                    POST /internal/%66ood/probe [signed SYSTEM] -> 200
                    POST /internal/food/probe [signed STAFF] -> 200
                    POST /internal/food/probe [signed STAFF] -> 403
                    GET /internal/food/missing [signed SYSTEM] -> 404
                    GET /internal/food/boom [signed SYSTEM] -> 500
                    GET /internal/other/probe [signed SYSTEM] -> 401
                    """);
            assertThat(filters(context)).isEqualTo("[[DisableEncodeUrlFilter, WebAsyncManagerIntegrationFilter, SecurityContextHolderFilter, HeaderWriterFilter, SecurityContextHolderAwareRequestFilter, AnonymousAuthenticationFilter, SessionManagementFilter, ExceptionTranslationFilter, AuthorizationFilter, FoodScopeVerificationFilter]]");
        }
    }

    @ParameterizedTest
    @ValueSource(classes = Host.class)
    void missingOrBlankTokenConfigurationRefusesEveryInternalCall(Class<?> host) throws Exception {
        for (var property : new String[] {"--unrelated=1", "--shop.services.internal-token=", "--shop.services.internal-token=   "}) {
            try (var context = start(host, property, "--shop.food.scope-key=" + KEY)) {
                assertThat(new Chain(port(context))
                        .call("GET", "/internal/food/probe")
                        .call("GET", "/internal/food/probe", HEADER, "")
                        .call("GET", "/internal/food/probe", HEADER, "   ")
                        .call("GET", "/internal/food/probe", HEADER, TOKEN)
                        .call("GET", "/actuator/health")
                        .lines.toString()).as(property).isEqualTo("""
                        GET /internal/food/probe -> 401
                        GET /internal/food/probe [] -> 401
                        GET /internal/food/probe [   ] -> 401
                        GET /internal/food/probe [right-token] -> 401
                        GET /actuator/health -> 200
                        """);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(classes = Host.class)
    void missingOrShortScopeKeyRefusesEvenSignedCalls(Class<?> host) throws Exception {
        for (var property : new String[] {"--unrelated=1", "--shop.food.scope-key=short"}) {
            try (var context = start(host, "--shop.services.internal-token=" + TOKEN, property)) {
                assertThat(new Chain(port(context))
                        .signed("GET", "/internal/food/probe", FoodScopeCredentials.Realm.SYSTEM, "")
                        .call("GET", "/actuator/health")
                        .lines.toString()).as(property).isEqualTo("""
                        GET /internal/food/probe [signed SYSTEM] -> 401
                        GET /actuator/health -> 200
                        """);
            }
        }
    }

    private static String snapshot(ConfigurableApplicationContext context) throws Exception {
        return new Chain(port(context))
                .call("GET", "/internal/food/probe")
                .call("GET", "/internal/food/probe", HEADER, "")
                .call("GET", "/internal/food/probe", HEADER, "wrong")
                .call("GET", "/internal/food/probe", HEADER, TOKEN + " x")
                .call("GET", "/internal/food/probe", HEADER, TOKEN)
                .call("POST", "/internal/food/probe", HEADER, TOKEN)
                .call("POST", "/internal/food/probe", HEADER, "wrong")
                .call("GET", "/internal/%66ood/probe")
                .call("GET", "/internal/%66ood/probe", HEADER, TOKEN)
                .call("GET", "/internal/food/missing", HEADER, TOKEN)
                .call("GET", "/internal/food/boom", HEADER, TOKEN)
                .call("GET", "/internal/food", HEADER, TOKEN)
                .call("GET", "/internal/foodx/probe", HEADER, TOKEN)
                .call("GET", "/internal/other/probe", HEADER, TOKEN)
                .call("GET", "/internal/job/declarations")
                .call("POST", "/internal/job/sample/run")
                .call("GET", "/actuator/health")
                .call("GET", "/actuator/health/liveness")
                .call("GET", "/actuator/health/readiness")
                .call("POST", "/actuator/health")
                .call("GET", "/actuator/health/db", HEADER, TOKEN)
                .call("GET", "/actuator/info", HEADER, TOKEN)
                .call("GET", "/biz/probe", HEADER, TOKEN)
                .call("GET", "/error", HEADER, TOKEN)
                .call("GET", "/", HEADER, TOKEN)
                .signed("GET", "/internal/food/probe", FoodScopeCredentials.Realm.SYSTEM, "")
                .signed("POST", "/internal/food/probe", FoodScopeCredentials.Realm.SYSTEM, "{}")
                .signed("POST", "/internal/%66ood/probe", FoodScopeCredentials.Realm.SYSTEM, "{}")
                .signed("POST", "/internal/food/probe", FoodScopeCredentials.Realm.STAFF, "{\"storeNo\":\"S\"}")
                .signed("POST", "/internal/food/probe", FoodScopeCredentials.Realm.STAFF, "{\"storeNo\":\"OTHER\"}")
                .signed("GET", "/internal/food/missing", FoodScopeCredentials.Realm.SYSTEM, "")
                .signed("GET", "/internal/food/boom", FoodScopeCredentials.Realm.SYSTEM, "")
                .signed("GET", "/internal/other/probe", FoodScopeCredentials.Realm.SYSTEM, "")
                .lines.toString();
    }

    private static String filters(ConfigurableApplicationContext context) {
        return context.getBean(FilterChainProxy.class).getFilterChains().stream()
                .map(chain -> chain.getFilters().stream()
                        .map(filter -> filter.getClass().getSimpleName())
                        .toList().toString())
                .toList().toString();
    }

    private static ConfigurableApplicationContext start(Class<?> host, String... properties) {
        var args = new String[properties.length + 2];
        args[0] = "--server.port=0";
        args[1] = "--server.address=127.0.0.1";
        System.arraycopy(properties, 0, args, 2, properties.length);
        return new SpringApplicationBuilder(host).web(WebApplicationType.SERVLET).run(args);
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

        /** 令牌正确，另带一张范围凭证。 */
        Chain signed(String method, String path, FoodScopeCredentials.Realm realm, String body) throws Exception {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            var claims = new FoodScopeCredentials.Claims(realm, "E", List.of("S"), "A",
                    Instant.now().getEpochSecond() + 60, FoodScopeCredentials.digest(method, path, bytes));
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .method(method, HttpRequest.BodyPublishers.ofByteArray(bytes))
                    .header(HEADER, TOKEN)
                    .header(FoodScopeCredentials.HEADER,
                            FoodScopeCredentials.sign(claims, FoodScopeCredentials.key(KEY)));
            lines.append(method).append(' ').append(path).append(" [signed ").append(realm).append("] -> ")
                    .append(client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode())
                    .append('\n');
            return this;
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
    @Import({FoodInternalSecurityConfiguration.class, Probe.class})
    static class Host { }

    @RestController
    static class Probe {
        @RequestMapping({"/internal/{service}/probe", "/internal/food", "/internal/job/declarations",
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
