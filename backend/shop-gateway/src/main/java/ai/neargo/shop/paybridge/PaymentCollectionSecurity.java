package ai.neargo.shop.paybridge;

import ai.neargo.shop.common.codec.AesGcm;
import ai.neargo.shop.common.codec.Digests;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

import javax.crypto.spec.SecretKeySpec;

/** Fixed raw-body signing and authenticated opaque account/store cursors. */
public final class PaymentCollectionSecurity {
    private final PaymentCollectionProperties properties;
    private final Clock clock;
    private final SecretKeySpec cursorKey;
    private final SecureRandom random = new SecureRandom();

    public PaymentCollectionSecurity(PaymentCollectionProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        cursorKey = new SecretKeySpec(
                Digests.sha256(properties.getCursorSecret().getBytes(StandardCharsets.UTF_8)), "AES");
    }

    /** HTTP 入口：签名对，且时间戳在 5 分钟内。 */
    public void verify(
            String timestamp, String nonce, String environment, String signature, String raw) {
        if (Math.abs(clock.instant().getEpochSecond() - Long.parseLong(timestamp)) > 300) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        verifySignature(timestamp, nonce, environment, signature, raw);
    }

    /** 只验签、不看时效：MQ 消息可能积压，重放由回执唯一键挡住。 */
    public void verifySignature(
            String timestamp, String nonce, String environment, String signature, String raw) {
        if (properties.secretFor(environment) == null
                || !MessageDigest.isEqual(
                        signature.getBytes(StandardCharsets.US_ASCII),
                        signature(timestamp, nonce, environment, raw)
                                .getBytes(StandardCharsets.US_ASCII))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }

    public String signature(String timestamp, String nonce, String environment, String raw) {
        return HexFormat.of()
                .formatHex(
                        Digests.hmacSha256(
                                properties.secretFor(environment).getBytes(StandardCharsets.UTF_8),
                                (timestamp + "\n" + nonce + "\n" + environment + "\n" + raw)
                                        .getBytes(StandardCharsets.UTF_8)));
    }

    public String cursor(String scope, long sequence) {
        byte[] iv = new byte[12];
        random.nextBytes(iv);
        byte[] encrypted;
        try {
            encrypted =
                    AesGcm.seal(
                            cursorKey,
                            iv,
                            (scope
                                            + "\n"
                                            + sequence
                                            + "\n"
                                            + (clock.millis() + properties.getRetentionMs()))
                                    .getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid cursor", e);
        }
        byte[] token = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, token, 0, iv.length);
        System.arraycopy(encrypted, 0, token, iv.length, encrypted.length);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(token);
    }

    public long sequence(String cursor, String scope) {
        try {
            byte[] token = Base64.getUrlDecoder().decode(cursor);
            if (token.length < 29) throw new IllegalArgumentException("cursor length");
            String[] fields =
                    new String(
                                    AesGcm.open(
                                            cursorKey,
                                            Arrays.copyOf(token, 12),
                                            Arrays.copyOfRange(token, 12, token.length)),
                                    StandardCharsets.UTF_8)
                            .split("\n", -1);
            if (fields.length != 3) throw new IllegalArgumentException("cursor format");
            if (!scope.equals(fields[0]))
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "cursor scope");
            if (Long.parseLong(fields[2]) < clock.millis())
                throw new ResponseStatusException(HttpStatus.CONFLICT, "resync_required");
            return Long.parseLong(fields[1]);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid cursor");
        } catch (GeneralSecurityException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid cursor", e);
        }
    }
}
