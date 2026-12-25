package ai.neargo.shop.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.job.api.JobHttpPaths;
import ai.neargo.shop.svc.InternalHttp;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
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
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 公共安全链本身的规则。走真实端口：错误派发那一段 MockMvc 看不到。 */
class InternalServerSecurityTest {
    private static final String TOKEN = "right-token";

    @Test
    void onlyThePrefixWithTheRightTokenAndNamedPathsAreReachable() throws Exception {
        try (var context = start(Plain.class, TOKEN)) {
            assertThat(status(context, "/internal/sample/probe", TOKEN)).isEqualTo(200);
            assertThat(status(context, "/internal/sample/probe", null)).isEqualTo(401);
            assertThat(status(context, "/internal/sample/probe", "wrong")).isEqualTo(401);
            assertThat(status(context, "/internal/%73ample/probe", null)).isEqualTo(401);
            assertThat(status(context, "/internal/other/probe", TOKEN)).isEqualTo(401);
            assertThat(status(context, "/biz/probe", TOKEN)).isEqualTo(401);
            assertThat(status(context, "/actuator/health", null)).isEqualTo(200);
            assertThat(status(context, "/actuator/health/readiness", null)).isEqualTo(200);
            assertThat(status(context, "/actuator/info", TOKEN)).isEqualTo(401);
            assertThat(status(context, "/internal/job/declarations", null)).isEqualTo(200);
            assertThat(status(context, "/internal/job/sample/run", null)).isEqualTo(200);
            assertThat(status(context, "/internal/job/sample/run/extra", null)).isEqualTo(401);
        }
    }

    /** 名单里误写了内部前缀下的路径，也不能绕过令牌。 */
    @Test
    void openListCannotPunchAHoleInTheProtectedPrefix() throws Exception {
        try (var context = start(Plain.class, TOKEN)) {
            assertThat(status(context, "/internal/sample/mistake", null)).isEqualTo(401);
            assertThat(status(context, "/internal/sample/mistake", TOKEN)).isEqualTo(200);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void unconfiguredTokenClosesThePrefix(String configured) throws Exception {
        try (var context = start(Plain.class, configured)) {
            for (var given : new String[] {null, "", "   ", TOKEN})
                assertThat(status(context, "/internal/sample/probe", given)).isEqualTo(401);
            assertThat(status(context, "/actuator/health", null)).isEqualTo(200);
        }
    }

    @Test
    void errorStatusesAreVisibleOnlyWhenTheErrorDispatchIsOpen() throws Exception {
        try (var context = start(Plain.class, TOKEN)) {
            assertThat(status(context, "/internal/sample/missing", TOKEN)).isEqualTo(401);
        }
        try (var context = start(Guarded.class, TOKEN)) {
            assertThat(status(context, "/internal/sample/missing", TOKEN)).isEqualTo(404);
            assertThat(status(context, "/internal/sample/missing", null)).isEqualTo(401);
            assertThat(status(context, "/error", TOKEN)).isEqualTo(401);
        }
    }

    @Test
    void extraFilterRunsAfterTheTokenCheck() throws Exception {
        try (var context = start(Guarded.class, TOKEN)) {
            assertThat(status(context, "/internal/sample/blocked", null)).isEqualTo(401);
            assertThat(status(context, "/internal/sample/blocked", TOKEN)).isEqualTo(403);
            assertThat(status(context, "/internal/sample/probe", TOKEN)).isEqualTo(200);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/**", "/internal/**", "/internal/sample", "/internal/sample/*", "/biz/sample/**"})
    void prefixMustNameOneInternalService(String prefix) {
        assertThatThrownBy(() -> InternalServerSecurity.protect(prefix, TOKEN))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void openPathsCannotUseWildcards() {
        assertThatThrownBy(() -> InternalServerSecurity.protect("/internal/sample/**", TOKEN).open("/actuator/**"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static ConfigurableApplicationContext start(Class<?> chain, String token) {
        return new SpringApplicationBuilder(Host.class, chain).web(WebApplicationType.SERVLET).run(
                "--server.port=0", "--server.address=127.0.0.1", "--shop.services.internal-token=" + token);
    }

    private static int status(ConfigurableApplicationContext context, String path, String token) throws Exception {
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (token != null) {
            request.header(InternalHttp.TOKEN_HEADER, token);
        }
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({PropertyPlaceholderAutoConfiguration.class, TomcatServletWebServerAutoConfiguration.class,
            DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class, ErrorMvcAutoConfiguration.class,
            SecurityFilterAutoConfiguration.class})
    @Import(Probe.class)
    static class Host { }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    static class Plain {
        @Bean
        SecurityFilterChain chain(HttpSecurity http, @Value("${shop.services.internal-token:}") String token)
                throws Exception {
            return InternalServerSecurity.protect("/internal/sample/**", token)
                    .openHealth()
                    .open(JobHttpPaths.DECLARATIONS, JobHttpPaths.RUN, "/internal/sample/mistake")
                    .build(http);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    static class Guarded {
        @Bean
        SecurityFilterChain chain(HttpSecurity http, @Value("${shop.services.internal-token:}") String token)
                throws Exception {
            return InternalServerSecurity.protect("/internal/sample/**", token)
                    .openErrorDispatch()
                    .afterAuthorization((request, response, chain) -> {
                        if (((HttpServletRequest) request).getRequestURI().endsWith("/blocked")) {
                            ((HttpServletResponse) response).sendError(403);
                        } else {
                            chain.doFilter(request, response);
                        }
                    })
                    .build(http);
        }
    }

    @RestController
    static class Probe {
        @RequestMapping({"/internal/{service}/probe", "/internal/sample/blocked", "/internal/sample/mistake",
                "/biz/probe", "/actuator/health", "/actuator/health/{part}", "/actuator/info",
                "/internal/job/declarations", "/internal/job/{handler}/run"})
        String ok() {
            return "ok";
        }
    }
}
