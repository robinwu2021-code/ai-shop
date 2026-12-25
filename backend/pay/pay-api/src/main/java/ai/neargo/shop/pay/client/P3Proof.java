package ai.neargo.shop.pay.client;

import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.pay.client.PayBizInternalApi.TerminalBinding;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/** Short-lived store authorization. Both services sign the same length-delimited binding. */
public final class P3Proof {
    private P3Proof() {}

    public static String issue(String key, TerminalBinding b, long now) {
        if (key == null || key.isBlank() || key.length() < 32) throw new IllegalStateException("P3 signing key missing");
        var signed = new ByteArrayOutputStream();
        for (String field : new String[]{"p3-v1", Long.toString(now), b.sn(), b.terminalNo(),
                b.merchantNo(), b.storeNo(), b.revision(), b.readerKit()}) {
            byte[] value = field.getBytes(StandardCharsets.UTF_8);
            signed.writeBytes(Integer.toString(value.length).getBytes(StandardCharsets.US_ASCII));
            signed.write(':');
            signed.writeBytes(value);
        }
        return now + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(
                Digests.hmacSha256(key.getBytes(StandardCharsets.UTF_8), signed.toByteArray()));
    }

    public static boolean valid(String key, TerminalBinding b, String proof, long now) {
        if (proof == null || !proof.matches("[0-9]{10}[.][A-Za-z0-9_-]{43}")) return false;
        long issued = Long.parseLong(proof.substring(0, 10));
        return issued >= now - 120 && issued <= now + 10 && MessageDigest.isEqual(
                issue(key, b, issued).getBytes(StandardCharsets.US_ASCII), proof.getBytes(StandardCharsets.US_ASCII));
    }
}
