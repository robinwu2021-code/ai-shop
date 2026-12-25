package ai.neargo.shop.storedvalue.service;

import ai.neargo.shop.common.codec.Digests;
import java.util.Arrays;
import java.util.Objects;
import java.util.stream.Collectors;

/** 请求内容摘要：同一个请求号换了内容就能认出来。 */
public final class StoredValueDigests {

    private StoredValueDigests() {
    }

    public static String hash(Object... fields) {
        String text = Arrays.stream(fields).map(f -> Objects.toString(f, "")).collect(Collectors.joining("\u0001"));
        return Digests.sha256Hex(text);
    }
}
