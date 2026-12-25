package ai.neargo.shop.trade.order.service.create;

import ai.neargo.shop.common.codec.Digests;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

/** Deterministic owner evidence, never a digest of low-entropy contact data. */
public final class CheckoutDigests {
    private CheckoutDigests() {}

    /** Canonicalize map ordering so equivalent frozen evidence yields the same SHA-256 digest. */
    public static String hash(ObjectMapper json, Object value) {
        return Digests.sha256Hex(
                json.writer()
                        .with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                        .writeValueAsString(value));
    }
}
