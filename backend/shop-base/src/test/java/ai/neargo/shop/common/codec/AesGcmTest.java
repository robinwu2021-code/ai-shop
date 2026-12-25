package ai.neargo.shop.common.codec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class AesGcmTest {

    private static final SecretKeySpec KEY =
            new SecretKeySpec("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII), "AES");
    private static final byte[] PLAIN = "中文门店·珍珠奶茶".getBytes(StandardCharsets.UTF_8);
    private static final byte[] IV = "iv-12-bytes!".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] AAD = "member-guest-v1".getBytes(StandardCharsets.US_ASCII);

    /** 密文由旧的手机号加密实现产出：iv 在前，密文与标签在后。 */
    @Test
    void opensWhatTheOldImplementationSealed() throws Exception {
        byte[] stored = Base64.getDecoder()
                .decode("q/bQpz2rkKDbO1LeFQw9JHEW31bU94WByvICoTdoVOZQvrTuNxC2mQsXOKSKUiz4O/FNrbOi");

        assertThat(AesGcm.open(KEY, Arrays.copyOf(stored, 12), Arrays.copyOfRange(stored, 12, stored.length)))
                .isEqualTo(PLAIN);
    }

    /** 反向：新实现的产出与各处原来的直接写法逐字节相同，旧程序照样解得开。 */
    @Test
    void sealsExactlyAsTheOldInlineCodeDid() throws Exception {
        assertThat(AesGcm.seal(KEY, IV, PLAIN)).isEqualTo(inline(false));
        assertThat(AesGcm.seal(KEY, IV, PLAIN, AAD)).isEqualTo(inline(true));
        assertThat(AesGcm.open(KEY, IV, inline(true), AAD)).isEqualTo(PLAIN);
    }

    @Test
    void rejectsTamperedCiphertextAndForeignAad() throws Exception {
        byte[] sealed = AesGcm.seal(KEY, IV, PLAIN, AAD);
        assertThatThrownBy(() -> AesGcm.open(KEY, IV, sealed)).isInstanceOf(GeneralSecurityException.class);
        sealed[0] ^= 1;
        assertThatThrownBy(() -> AesGcm.open(KEY, IV, sealed, AAD)).isInstanceOf(GeneralSecurityException.class);
    }

    private static byte[] inline(boolean aad) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, KEY, new GCMParameterSpec(128, IV));
        if (aad) {
            cipher.updateAAD(AAD);
        }
        return cipher.doFinal(PLAIN);
    }
}
