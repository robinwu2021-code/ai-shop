package ai.neargo.shop.portal.internal;

import org.springframework.boot.test.context.TestConfiguration;

import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.ApiResponseWrapper;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.spi.member.CustomerIdentityInternalApi;
import ai.neargo.shop.spi.member.CustomerIdentityPort;
import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.security.DelegatedIdentity;
import ai.neargo.shop.svc.InternalHttp;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 核验账号的内部接口：真实 HTTP 入口与全局异常处理，账号事实是受控的。 */
class CustomerIdentityMachineTransportTest {
    @Test void consumerProofAndNestedIdentitySurviveActualTcp() throws Exception {
        try (var host = new SpringApplicationBuilder(Host.class).web(WebApplicationType.SERVLET)
                .run("--server.port=0", "--server.address=127.0.0.1", "--shop.services.internal-token=owner-key")) {
            String url = "http://127.0.0.1:" + ((WebServerApplicationContext) host).getWebServer().getPort();
            var http = new InternalHttp(service -> Optional.of(url), "owner-key");
            var proof = http.client("PLATFORM", CustomerIdentityInternalApi.class, Duration.ofSeconds(2));
            var consumer = new DelegatedIdentity("MAIN", "CONSUMER", "USR", "C");
            var c = new EntitlementContext("MAIN", "C", "request", "a".repeat(64));
            assertThat(proof.verifyConsumerProof(new CustomerIdentityInternalApi.ProofRequest(consumer, c, "mc1"))
                    .customer().userNo()).isEqualTo("C");
        }
        assertThat(SecurityUtils.currentUser()).isEmpty();
        var outer = new DelegatedIdentity("MAIN", "MERCHANT", "MCH", "OUTER");
        DelegatedIdentityContext.call(outer, () -> {
            assertThatThrownBy(() -> DelegatedIdentityContext.call(
                    new DelegatedIdentity("MAIN", "CONSUMER", "USR", "C"), () -> {
                        throw new IllegalStateException("failed");
                    })).isInstanceOf(IllegalStateException.class);
            assertThat(DelegatedIdentityContext.current()).isEqualTo(outer); return null;
        });
    }
    @Test void strictReferenceIngressRetainsMachineAuthenticationNamespaceAndExplicitFailure() throws Exception {
        try (var host = new SpringApplicationBuilder(Host.class).web(WebApplicationType.SERVLET)
                .run("--server.port=0", "--server.address=127.0.0.1", "--shop.services.internal-token=owner-key")) {
            String url = "http://127.0.0.1:" + ((WebServerApplicationContext) host).getWebServer().getPort();
            var api = new InternalHttp(service -> Optional.of(url), "owner-key")
                    .client("PLATFORM", CustomerIdentityInternalApi.class, Duration.ofSeconds(2));
            var c = new EntitlementContext("MAIN", "U", "strict", "c".repeat(64));
            var i = new DelegatedIdentity("MAIN", "MERCHANT", "MCH", "U");
            var q = new CustomerIdentityPort.ReferenceQuery("E", "S", "cr1");
            var request = new CustomerIdentityInternalApi.ClaimReferenceRequest(i, c, q);
            var result = api.resolveClaimReference(request);
            assertThat(result.request()).isEqualTo(request); assertThat(result.customer().userNo()).isEqualTo("CUSTOMER");
            var json = new ObjectMapper();
            assertThat(strictStatus(url, json.writeValueAsString(request), "bad")).isEqualTo(401);
            assertThat(strictStatus(url, "{}", "owner-key")).isEqualTo(400);
            var spoof = new CustomerIdentityInternalApi.ClaimReferenceRequest(
                    new DelegatedIdentity("MAIN", "MERCHANT", "USR", "OTHER"), c, q);
            assertThat(strictStatus(url, json.writeValueAsString(spoof), "owner-key")).isEqualTo(403);
            for (var failure : java.util.Map.of("FORBIDDEN", 403, "NOT_FOUND", 404).entrySet()) {
                var denied = new CustomerIdentityInternalApi.ClaimReferenceRequest(i, c,
                        new CustomerIdentityPort.ReferenceQuery("E", "S", failure.getKey()));
                assertThat(strictStatus(url, json.writeValueAsString(denied), "owner-key"))
                        .isEqualTo(failure.getValue());
            }
        }
        assertThat(SecurityUtils.currentUser()).isEmpty();
    }
    private int strictStatus(String url, String body, String token) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url
                + CustomerIdentityInternalApi.CLAIM_REFERENCE_PATH)).header(InternalHttp.TOKEN_HEADER, token)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString()).statusCode();
    }
    @TestConfiguration(proxyBeanMethods = false)
    @ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class})
    @Import({InternalCustomerIdentityController.class,
            GlobalExceptionHandler.class, ApiResponseWrapper.class})
    static class Host {
        @Bean CustomerIdentityPort customers() {
            return new CustomerIdentityPort() {
                @Override public ResolvedCustomer resolveReference(EntitlementContext c, ReferenceQuery q) {
                    return new ResolvedCustomer("CUSTOMER");
                }
                @Override public ResolvedCustomer resolveClaimReference(EntitlementContext c, ReferenceQuery q) {
                    assertThat(SecurityUtils.requireUser().realm().name()).isEqualTo("MERCHANT");
                    assertThat(SecurityUtils.requireUser().subjectKind().name()).isEqualTo("MCH");
                    assertThat(SecurityUtils.requireUser().userNo()).isEqualTo(c.actorNo());
                    if (!"cr1".equals(q.customerRef())) { throw BizException.of(ErrorCode.valueOf(q.customerRef())); }
                    return new ResolvedCustomer("CUSTOMER");
                }
                @Override public ResolvedCustomer verifyConsumerProof(EntitlementContext c, String code) {
                    assertThat(SecurityUtils.requireUser().realm().name()).isEqualTo("CONSUMER");
                    assertThat(SecurityUtils.requireUser().userNo()).isEqualTo(c.actorNo());
                    return new ResolvedCustomer(c.actorNo());
                }
            };
        }
    }
}
