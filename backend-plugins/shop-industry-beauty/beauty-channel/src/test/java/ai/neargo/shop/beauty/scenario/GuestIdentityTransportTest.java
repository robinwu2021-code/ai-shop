package ai.neargo.shop.beauty.scenario;

import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.beauty.port.RemoteCustomerIdentityPort;
import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.member.CustomerIdentityInternalApi;
import ai.neargo.shop.spi.member.CustomerIdentityPort;
import ai.neargo.shop.spi.security.DelegatedIdentity;
import ai.neargo.shop.svc.InternalHttp;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real TCP tests treat malformed or mismatched owner echoes, including HTTP200 error bodies, as unavailable. */
class GuestIdentityTransportTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DelegatedIdentity ID = new DelegatedIdentity("MAIN", "MERCHANT", "USR", "U");
    @Test void consumerProofMustEchoCurrentConsumerContextOriginalCodeAndActualSameUser() throws Exception {
        try (var tcp = new Tcp()) {
            var port = new RemoteCustomerIdentityPort(tcp.http().client("PLATFORM", CustomerIdentityInternalApi.class,
                    Duration.ofSeconds(2)));
            var consumer = new DelegatedIdentity("MAIN", "CONSUMER", "USR", "C");
            var c = new EntitlementContext("MAIN", "C", "request", "b".repeat(64));
            DelegatedIdentityContext.call(consumer, () -> {
                tcp.reply = body -> {
                    var req = JSON.readValue(body, CustomerIdentityInternalApi.ProofRequest.class);
                    assertThat(req.identity()).isEqualTo(consumer); assertThat(req.memberCode()).isEqualTo("mc1");
                    return json(new CustomerIdentityInternalApi.ProofResolution(req,
                            new CustomerIdentityPort.ResolvedCustomer("C")));
                };
                assertThat(port.verifyConsumerProof(c, "mc1").userNo()).isEqualTo("C");
                tcp.reply = body -> json(new CustomerIdentityInternalApi.ProofResolution(
                        new CustomerIdentityInternalApi.ProofRequest(consumer, c, "different"),
                        new CustomerIdentityPort.ResolvedCustomer("C")));
                assertThatThrownBy(() -> port.verifyConsumerProof(c, "mc1")).isInstanceOf(IllegalStateException.class);
                tcp.reply = body -> json(new CustomerIdentityInternalApi.ProofResolution(
                        new CustomerIdentityInternalApi.ProofRequest(consumer, c, "mc1"),
                        new CustomerIdentityPort.ResolvedCustomer("OTHER")));
                assertThatThrownBy(() -> port.verifyConsumerProof(c, "mc1")).isInstanceOf(IllegalStateException.class);
                return null;
            });
        }
    }
    @Test void strictClaimReferenceCannotUseLegacyCapabilityOrMismatchedEcho() throws Exception {
        var context = new EntitlementContext("MAIN", "U", "strict", "c".repeat(64));
        var query = new CustomerIdentityPort.ReferenceQuery("E", "S", "cr1_" + "c".repeat(43));
        CustomerIdentityPort legacy = (c, q) -> new CustomerIdentityPort.ResolvedCustomer("LEGACY");
        assertThatThrownBy(() -> legacy.resolveClaimReference(context, query))
                .isInstanceOf(UnsupportedOperationException.class);
        try (var tcp = new Tcp()) {
            var port = new RemoteCustomerIdentityPort(tcp.http().client("PLATFORM", CustomerIdentityInternalApi.class,
                    Duration.ofSeconds(2)));
            DelegatedIdentityContext.call(ID, () -> {
                tcp.reply = body -> {
                    var request = JSON.readValue(body, CustomerIdentityInternalApi.ClaimReferenceRequest.class);
                    assertThat(request.identity()).isEqualTo(ID); assertThat(request.context()).isEqualTo(context);
                    assertThat(request.query()).isEqualTo(query);
                    return json(new CustomerIdentityInternalApi.ClaimReferenceResolution(request,
                            new CustomerIdentityPort.ResolvedCustomer("CUSTOMER")));
                };
                assertThat(port.resolveClaimReference(context, query).userNo()).isEqualTo("CUSTOMER");
                for (String field : new String[]{"kind", "actor", "entity", "store", "proof"}) {
                    var identity = new DelegatedIdentity("MAIN", "MERCHANT", field.equals("kind") ? "MCH" : "USR",
                            field.equals("actor") ? "OTHER" : "U");
                    var changed = new CustomerIdentityPort.ReferenceQuery(field.equals("entity") ? "OTHER" : "E",
                            field.equals("store") ? "OTHER" : "S", field.equals("proof") ? "OTHER" : query.customerRef());
                    tcp.reply = body -> json(new CustomerIdentityInternalApi.ClaimReferenceResolution(
                            new CustomerIdentityInternalApi.ClaimReferenceRequest(identity, context, changed),
                            new CustomerIdentityPort.ResolvedCustomer("CUSTOMER")));
                    assertThatThrownBy(() -> port.resolveClaimReference(context, query))
                            .isInstanceOf(IllegalStateException.class);
                }
                tcp.reply = body -> "{\"code\":503,\"message\":\"unavailable\"}";
                assertThatThrownBy(() -> port.resolveClaimReference(context, query)).isInstanceOf(RuntimeException.class);
                return null;
            });
        }
    }
    private static String json(Object value) { return JSON.writeValueAsString(value); }
    private static final class Tcp implements AutoCloseable {
        final HttpServer server;
        final AtomicInteger calls = new AtomicInteger();
        Function<String, String> reply = body -> "{}";
        int status = 200;
        Tcp() throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try {
                    assertThat(exchange.getRequestHeaders().getFirst(InternalHttp.TOKEN_HEADER)).isEqualTo("key");
                    calls.incrementAndGet();
                    byte[] body = reply.apply(new String(exchange.getRequestBody().readAllBytes(),
                            StandardCharsets.UTF_8))
                            .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(status, body.length); exchange.getResponseBody().write(body);
                } finally { exchange.close(); }
            });
            server.start();
        }
        InternalHttp http() {
            return new InternalHttp(service -> Optional.of("http://127.0.0.1:" + server.getAddress().getPort()), "key");
        }
        @Override public void close() { server.stop(0); }
    }
}
