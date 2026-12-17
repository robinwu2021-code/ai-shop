package ai.neargo.shop.pay.client;

import ai.neargo.shop.pay.client.PayBizInternalApi.TerminalBinding;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Short-lived store authorization. Both services sign the same length-delimited binding. */
public final class P3Proof {
    private P3Proof() {}

    public static String issue(String key, TerminalBinding b, long now) {
        if (key == null || key.isBlank() || key.length() < 32) throw new IllegalStateException("P3 signing key missing");
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            for (String field : new String[]{"p3-v1", Long.toString(now), b.sn(), b.terminalNo(),
                    b.merchantNo(), b.storeNo(), b.revision(), b.readerKit()}) {
                byte[] value = field.getBytes(StandardCharsets.UTF_8);
                mac.update(Integer.toString(value.length).getBytes(StandardCharsets.US_ASCII));
                mac.update((byte) ':');
                mac.update(value);
            }
            return now + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static boolean valid(String key, TerminalBinding b, String proof, long now) {
        if (proof == null || !proof.matches("[0-9]{10}[.][A-Za-z0-9_-]{43}")) return false;
        long issued = Long.parseLong(proof.substring(0, 10));
        return issued >= now - 120 && issued <= now + 10 && MessageDigest.isEqual(
                issue(key, b, issued).getBytes(StandardCharsets.US_ASCII), proof.getBytes(StandardCharsets.US_ASCII));
    }
}
