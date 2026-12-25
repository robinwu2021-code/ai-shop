package ai.neargo.shop.user.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 哈希是人档的匹配锚，密文供申诉时解出原号：期望值取自改用公共原语之前的真实输出。 */
class PhoneCryptoTest {

    private final PhoneCrypto crypto = new PhoneCrypto("pep", "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=");

    @Test
    void hashStaysTheIdentityAnchor() {
        assertThat(crypto.hash("138-0013 8000"))
                .isEqualTo("f9851e33cd67b72b9e50d182e963e3d3538318bb43d93517fb9c4ba018dca20a");
        assertThat(crypto.hash(null)).isNull();
    }

    @Test
    void opensStoredCiphertextAndRoundTrips() {
        assertThat(crypto.decrypt("9dT/N1dEcqzqvQ+6zQHBApaoH5vpRptxuHaKfjnjIgvXkCxrEpBN")).isEqualTo("13800138000");
        assertThat(crypto.decrypt(crypto.encrypt("13800138000"))).isEqualTo("13800138000");
    }
}
