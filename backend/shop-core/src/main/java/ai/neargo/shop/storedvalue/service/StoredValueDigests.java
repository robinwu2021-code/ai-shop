package ai.neargo.shop.storedvalue.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import java.util.stream.Collectors;

/** 请求内容摘要：同一个请求号换了内容就能认出来。 */
public final class StoredValueDigests {

    private StoredValueDigests() {
    }

    public static String hash(Object... fields) {
        String text = Arrays.stream(fields).map(f -> Objects.toString(f, "")).collect(Collectors.joining("\u0001"));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
