package ai.neargo.shop.common.codec;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * SHA-256 与 HMAC-SHA256 的唯一实现。十六进制一律小写，字符串一律按 UTF-8。
 *
 * <p>摘要大量落库，用于幂等与快照比对：这里的输出一个字节都不能变。
 * 前缀、截断、分隔符、长度前缀是各业务自己的格式，留在调用方。
 */
public final class Digests {

    private static final String HMAC_SHA256 = "HmacSHA256";

    private Digests() {
    }

    public static String sha256Hex(String text) {
        return sha256Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256Hex(byte[] bytes) {
        return HexFormat.of().formatHex(sha256(bytes));
    }

    public static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** 密钥为空数组时抛 {@link IllegalArgumentException}（JDK 的行为），是否已配密钥由调用方先判断。 */
    public static byte[] hmacSha256(byte[] key, byte[] bytes) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(key, HMAC_SHA256));
            return mac.doFinal(bytes);
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
