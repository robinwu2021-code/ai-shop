package ai.neargo.shop.common.codec;

import java.security.GeneralSecurityException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * AES-GCM 加解密原语，标签固定 128 位、拼在密文末尾。
 *
 * <p>密钥来源、IV 的生成与拼接、附加数据的内容、版本前缀、出错时抛什么，都由调用方决定，
 * 各处密文不能互换。所以受检异常原样抛出，不在这里转换。
 */
public final class AesGcm {

    private static final String TRANSFORM = "AES/GCM/NoPadding";
    private static final int TAG_BITS = 128;

    private AesGcm() {
    }

    /** @param aad 附加数据，按顺序计入校验；没有就不传 */
    public static byte[] seal(SecretKey key, byte[] iv, byte[] plain, byte[]... aad) throws GeneralSecurityException {
        return run(Cipher.ENCRYPT_MODE, key, iv, plain, aad);
    }

    /** 密文、IV、附加数据任一对不上都抛异常，不会返回错误明文。 */
    public static byte[] open(SecretKey key, byte[] iv, byte[] sealed, byte[]... aad) throws GeneralSecurityException {
        return run(Cipher.DECRYPT_MODE, key, iv, sealed, aad);
    }

    private static byte[] run(int mode, SecretKey key, byte[] iv, byte[] input, byte[]... aad)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(TRANSFORM);
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, iv));
        for (byte[] part : aad) {
            cipher.updateAAD(part);
        }
        return cipher.doFinal(input);
    }
}
