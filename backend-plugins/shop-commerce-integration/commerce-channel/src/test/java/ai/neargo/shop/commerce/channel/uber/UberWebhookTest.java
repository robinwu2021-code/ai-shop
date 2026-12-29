package ai.neargo.shop.commerce.channel.uber;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.spi.commerce.ChannelInboundGateway.Credential;
import ai.neargo.shop.spi.commerce.ChannelInboundGateway.Endpoint;
import ai.neargo.shop.spi.commerce.ChannelInboundGateway.RawMessage;
import ai.neargo.shop.spi.commerce.ChannelInboundGateway.VerificationRejected;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

class UberWebhookTest {
    private static final String KEY = "test-only-webhook-key";
    private static final String STORE = "00000000-0000-4000-8000-000000000001";
    private static final String ORDER = "00000000-0000-4000-8000-000000000002";
    private static final String BODY = """
            {"event_id":"a5219634-3f78-4533-8458-ac680bd47da9",
             "event_type":"orders.notification","event_time":1648190102,
             "meta":{"user_id":"%s","resource_id":"%s","status":"pos"}}
            """.formatted(STORE, ORDER);
    private final UberWebhook hook = new UberWebhook(KEY, true, "client");

    private RawMessage signed(String body, String environment) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        var raw = body.getBytes(StandardCharsets.UTF_8);
        return new RawMessage(raw, Map.of("x-environment", environment,
                "x-uber-signature", HexFormat.of().formatHex(mac.doFinal(raw))), Instant.now());
    }

    private Endpoint endpoint(String store) {
        return new Endpoint("E", "S", "C", "R", "PP", store, store, List.of(new Credential("A", "vault:1")));
    }

    @Test
    void preservesExactBytesAndTranslatesEvents() throws Exception {
        var message = signed(BODY, "sandbox");
        assertThat(hook.verifyStore(message)).isEqualTo(STORE);
        var event = hook.verify(endpoint(STORE), message);
        assertThat(event.externalOrderRef()).isEqualTo(ORDER);
        assertThat(event.eventType()).isEqualTo("ORDER_CREATED");
        assertThat(event.authorizationNo()).isEqualTo("A");
        assertThat(event.occurredAt()).isEqualTo(Instant.ofEpochSecond(1648190102L));
        for (String type : List.of("orders.failure", "orders.cancel")) {
            var cancel = hook.verify(endpoint(STORE), signed(BODY.replace("orders.notification", type), "sandbox"));
            assertThat(cancel.eventType()).isEqualTo("ORDER_CANCELLED");
        }
    }

    @Test
    void rejectsMutatedBytesInvalidSignatureAmbiguousStoreAndEnvironment() throws Exception {
        var message = signed(BODY, "sandbox");
        var tampered = new RawMessage(BODY.strip().getBytes(StandardCharsets.UTF_8), message.headers(), Instant.now());
        assertThatThrownBy(() -> hook.verifyStore(tampered)).isInstanceOf(VerificationRejected.class);
        assertThatThrownBy(() -> hook.verify(endpoint(ORDER), message)).isInstanceOf(VerificationRejected.class);
        for (var invalid : List.of(signed(BODY, "production"),
                signed(BODY.replace("\"user_id\"", "\"user_id\":\"other\",\"user_id\""), "sandbox"),
                signed(BODY + "{}", "sandbox"), signed(BODY.replace(ORDER, "../other"), "sandbox"),
                new RawMessage(message.bytes(), Map.of(), Instant.now()))) {
            assertThatThrownBy(() -> hook.verifyStore(invalid)).isInstanceOf(VerificationRejected.class);
        }
    }

    @Test
    void storeEventsUseWebhookMetadataAndCheckAudience() throws Exception {
        String body = """
                {"event_type":"store.deprovisioned","store_id":"%s",
                 "webhook_meta":{"client_id":"client","webhook_msg_timestamp":1648190102,
                 "webhook_msg_uuid":"a5219634-3f78-4533-8458-ac680bd47da9"}}
                """.formatted(STORE);
        var event = hook.verify(endpoint(STORE), signed(body, "sandbox"));
        assertThat(event.eventType()).isEqualTo("STORE_DEPROVISIONED");
        assertThat(event.externalOrderRef()).isNull();
        assertThatThrownBy(() -> hook.verifyStore(signed(body.replace("client", "other"), "sandbox")))
                .isInstanceOf(VerificationRejected.class);
    }
}
