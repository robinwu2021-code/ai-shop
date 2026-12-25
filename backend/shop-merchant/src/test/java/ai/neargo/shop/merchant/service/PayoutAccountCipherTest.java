package ai.neargo.shop.merchant.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PayoutAccountCipherTest {

    /** 密文由改用公共 AES-GCM 之前的实现产出。 */
    @Test
    void opensStoredCiphertextAndRoundTrips() {
        var cipher = new PayoutAccountCipher("MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=");
        assertThat(cipher.decrypt("iJNcqVk/43nhR5MqUqGlFnS0Hx13qR0uGO/ErG3CArlO2fmffNch")).isEqualTo("13800138000");
        assertThat(cipher.decrypt(cipher.encrypt("6222 0000"))).isEqualTo("6222 0000");
    }
}
