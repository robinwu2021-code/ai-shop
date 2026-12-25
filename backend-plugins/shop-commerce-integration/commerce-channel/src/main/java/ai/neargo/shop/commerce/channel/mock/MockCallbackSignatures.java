package ai.neargo.shop.commerce.channel.mock;

import ai.neargo.shop.common.codec.Digests;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

/** Mock protocol signs the original bytes and credential generation, never a reserialized event. */
public final class MockCallbackSignatures {
    private MockCallbackSignatures() {}

    public static String sign(String secret, String timestamp, String credentialRef, byte[] bytes) {
        var signed = new ByteArrayOutputStream();
        signed.writeBytes((timestamp + "\n" + credentialRef + "\n").getBytes(StandardCharsets.UTF_8));
        signed.writeBytes(bytes);
        return HexFormat.of()
                .formatHex(
                        Digests.hmacSha256(
                                secret.getBytes(StandardCharsets.UTF_8), signed.toByteArray()));
    }
}
