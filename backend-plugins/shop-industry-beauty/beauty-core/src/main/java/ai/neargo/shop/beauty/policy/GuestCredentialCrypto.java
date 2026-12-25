package ai.neargo.shop.beauty.policy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.codec.AesGcm;
import ai.neargo.shop.common.codec.Digests;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.spec.SecretKeySpec;

/**
 * 散客登记的联系方式与认领令牌的加密和摘要（原会员包 {@code MemberGuestCrypto}）。
 *
 * <p>附加校验内容是固定串加租户、主体、门店、散客号、用途，两个固定串与密钥都不能改：从会员库搬来的旧密文和旧令牌要照样能用。
 * 没配密钥时只有登记不可用。
 */
public final class GuestCredentialCrypto {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String AAD_PREFIX = "member-guest-v1";
    private final byte[] key;
    public GuestCredentialCrypto(String configured) {
        byte[] decoded;
        try { decoded = Base64.getDecoder().decode(configured); }
        catch (IllegalArgumentException malformed) { decoded = null; }
        key = decoded != null && decoded.length == 32 ? decoded : null;
    }
    private void requireAvailable() {
        if (key == null) { throw BizException.of(ErrorCode.MEMBER_GUEST_UNAVAILABLE); }
    }
    public String encrypt(String tenant, String entity, String store, String guest, String purpose, String value) {
        requireAvailable();
        if (value == null) { return null; }
        byte[] iv = new byte[12]; RANDOM.nextBytes(iv);
        try {
            byte[] encrypted = AesGcm.seal(new SecretKeySpec(key, "AES"), iv, value.getBytes(StandardCharsets.UTF_8),
                    frame(AAD_PREFIX, tenant, entity, store, guest, purpose));
            return "v1." + Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + encrypted.length)
                    .put(iv).put(encrypted).array());
        } catch (GeneralSecurityException unavailable) { throw BizException.of(ErrorCode.MEMBER_GUEST_UNAVAILABLE); }
    }
    public String decrypt(String tenant, String entity, String store, String guest, String purpose, String value) {
        requireAvailable();
        if (value == null) { return null; }
        try {
            if (!value.startsWith("v1.")) { throw new GeneralSecurityException(); }
            var bytes = ByteBuffer.wrap(Base64.getDecoder().decode(value.substring(3)));
            if (bytes.remaining() < 28) { throw new GeneralSecurityException(); }
            byte[] iv = new byte[12]; bytes.get(iv);
            byte[] encrypted = new byte[bytes.remaining()]; bytes.get(encrypted);
            return new String(AesGcm.open(new SecretKeySpec(key, "AES"), iv, encrypted,
                    frame(AAD_PREFIX, tenant, entity, store, guest, purpose)), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException unavailable) {
            throw BizException.of(ErrorCode.MEMBER_GUEST_UNAVAILABLE);
        }
    }
    /** Low-entropy contact values must never become an offline guessing oracle through an unkeyed digest. */
    public String requestFingerprint(String... values) {
        requireAvailable();
        var signed = new ByteArrayOutputStream();
        signed.writeBytes(frame("member-guest-registration-request-v1"));
        signed.writeBytes(frame(values));
        return HexFormat.of().formatHex(Digests.hmacSha256(key, signed.toByteArray()));
    }
    public static String token() {
        byte[] bytes = new byte[32]; RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    public static String hash(String... values) {
        return Digests.sha256Hex(frame(values));
    }
    private static byte[] frame(String... values) {
        int length = 0;
        for (String value : values) {
            length += 4 + (value == null ? 0 : value.getBytes(StandardCharsets.UTF_8).length);
        }
        var out = ByteBuffer.allocate(length);
        for (String value : values) {
            byte[] bytes = value == null ? null : value.getBytes(StandardCharsets.UTF_8);
            out.putInt(bytes == null ? -1 : bytes.length);
            if (bytes != null) { out.put(bytes); }
        }
        return out.array();
    }
}
