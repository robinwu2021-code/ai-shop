package ai.neargo.shop.commerce.channel.uber;

import ai.neargo.shop.spi.commerce.ChannelInboundGateway.Endpoint;
import ai.neargo.shop.spi.commerce.ChannelInboundGateway.RawMessage;
import ai.neargo.shop.spi.commerce.ChannelInboundGateway.VerificationRejected;
import ai.neargo.shop.spi.commerce.ChannelInboundGateway.Verified;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** 先核实原始字节与应用身份，才允许用门店 UUID 选择连接。绝不跟随回调提供的 URL。 */
final class UberWebhook {
    private static final ObjectReader JSON = new ObjectMapper().reader()
            .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final SecretKeySpec key;
    private final String environment;
    private final String client;

    UberWebhook(String secret, boolean sandbox, String client) {
        if (secret == null || secret.isBlank() || client == null || client.isBlank()) {
            throw new IllegalArgumentException("Missing webhook configuration");
        }
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        environment = sandbox ? "sandbox" : "production";
        this.client = client;
    }

    String verifyStore(RawMessage raw) {
        return authenticated(raw).store();
    }

    Verified verify(Endpoint endpoint, RawMessage raw) {
        var event = authenticated(raw);
        if (!event.store().equals(endpoint.externalStoreRef())
                || !event.store().equals(endpoint.externalAccountRef())
                || endpoint.credentials().size() != 1) {
            throw new VerificationRejected();
        }
        return new Verified(event.id(), event.id(), event.type(), event.store(), event.order(), null,
                event.time(), endpoint.credentials().getFirst().authorizationNo(), "UBER_EVENT:" + event.id());
    }

    private record Event(String store, String order, String id, Instant time, String type) {}

    private Event authenticated(RawMessage raw) {
        String signature = raw.headers().get("x-uber-signature");
        if (!environment.equals(raw.headers().get("x-environment"))
                || signature == null || !signature.matches("[a-f0-9]{64}")) {
            throw new VerificationRejected();
        }
        try {
            byte[] bytes = raw.bytes();
            Mac signer = Mac.getInstance("HmacSHA256");
            signer.init(key);
            if (!MessageDigest.isEqual(signer.doFinal(bytes), HexFormat.of().parseHex(signature))) {
                throw new VerificationRejected();
            }
            return parse(JSON.readTree(bytes));
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("Webhook validation unavailable", unavailable);
        } catch (RuntimeException malformed) {
            throw new VerificationRejected();
        }
    }

    private Event parse(JsonNode body) {
        String type = switch (body.path("event_type").stringValue()) {
            case "orders.notification" -> "ORDER_CREATED";
            case "orders.cancel", "orders.failure" -> "ORDER_CANCELLED";
            case "orders.customer_order_edit" -> "ORDER_UPDATED";
            case "store.provisioned" -> "STORE_PROVISIONED";
            case "store.deprovisioned" -> "STORE_DEPROVISIONED";
            default -> throw new VerificationRejected();
        };
        if (type.startsWith("STORE_")) {
            var meta = body.path("webhook_meta");
            if (!client.equals(meta.path("client_id").stringValue())) throw new VerificationRejected();
            return new Event(uuid(body, "store_id"), null, uuid(meta, "webhook_msg_uuid"),
                    time(meta.path("webhook_msg_timestamp")), type);
        }
        var meta = body.path("meta");
        return new Event(uuid(meta, "user_id"), uuid(meta, "resource_id"), uuid(body, "event_id"),
                time(body.path("event_time")), type);
    }

    private static String uuid(JsonNode node, String key) {
        return UberApi.requireUuid(node.path(key).stringValue());
    }

    private static Instant time(JsonNode node) {
        if (!node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() <= 0
                || node.longValue() > 253402300799L) throw new VerificationRejected();
        return Instant.ofEpochSecond(node.longValue());
    }
}
