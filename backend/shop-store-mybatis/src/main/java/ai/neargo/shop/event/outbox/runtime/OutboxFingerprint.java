package ai.neargo.shop.event.outbox.runtime;

import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import tools.jackson.databind.ObjectMapper;

/** Exact native store fingerprint shared with frozen historical-envelope verification. */
public final class OutboxFingerprint {
    private OutboxFingerprint() { }

    public static String fingerprint(ObjectMapper json, OutboxEnvelope e) {
        try {
            Object value = canonical(json.readValue(e.payload(), Object.class));
            String content = json.writeValueAsString(List.of(e.sourceSystem(), e.sourceEventNo(), e.eventType(),
                    e.schemaVersion(), e.aggregateType(), e.aggregateId(), e.streamKey(),
                            e.occurredAt().toString(), value));
            return Digests.sha256Hex(content);
        } catch (Exception failure) {
            throw new IllegalArgumentException("Invalid outbox JSON", failure);
        }
    }

    public static Object canonical(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            map.forEach((key, v) -> sorted.put(key.toString(), canonical(v)));
            return sorted;
        }
        if (value instanceof List<?> list) return list.stream().map(OutboxFingerprint::canonical).toList();
        if (value instanceof Number n) return new BigDecimal(n.toString()).stripTrailingZeros();
        return value;
    }

    public static String legacyChecksum(ObjectMapper json, String aggregateType, String aggregateId, String eventType,
            String payload, Instant createdAt) {
        return Digests.sha256Hex(json.writeValueAsString(List.of(aggregateType, aggregateId, eventType,
                canonical(json.readValue(payload, Object.class)), createdAt.toString())));
    }
}
