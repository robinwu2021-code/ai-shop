package ai.neargo.shop.beauty.policy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 密文绑定租户、主体、门店、散客与用途；算法必须与原会员包一致。 */
class GuestCredentialCryptoTest {
    @Test void randomizedAuthenticatedEncryptionSupportsUtf8AndBindsEveryOwnerField() {
        var cipher = new GuestCredentialCrypto("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        String contact = "\u987e".repeat(128);
        String encrypted = cipher.encrypt("MAIN", "E", "S", "G", "contact", contact);
        assertThat(encrypted).doesNotContain(contact);
        assertThat(cipher.encrypt("MAIN", "E", "S", "G", "contact", contact)).isNotEqualTo(encrypted);
        assertThat(cipher.decrypt("MAIN", "E", "S", "G", "contact", encrypted)).isEqualTo(contact);
        for (String[] changed : new String[][]{{"OTHER", "E", "S", "G", "contact"},
                {"MAIN", "X", "S", "G", "contact"}, {"MAIN", "E", "X", "G", "contact"},
                {"MAIN", "E", "S", "X", "contact"}, {"MAIN", "E", "S", "G", "claim-token"}}) {
            assertThatThrownBy(() -> cipher.decrypt(changed[0], changed[1], changed[2], changed[3],
                    changed[4], encrypted))
                    .isInstanceOfSatisfying(BizException.class,
                            ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.MEMBER_GUEST_UNAVAILABLE));
        }
        assertThatThrownBy(() -> cipher.decrypt("MAIN", "E", "S", "G", "contact", "v1.AAAA"))
                .isInstanceOf(BizException.class);
    }
    @Test void absentMalformedOrWrongSizedKeysDisableCapabilityInsteadOfInventingDefault() {
        for (String key : new String[]{"", "not-base64", "AAAA"}) {
            var cipher = new GuestCredentialCrypto(key);
            assertThatThrownBy(() -> cipher.requestFingerprint("x")).isInstanceOfSatisfying(BizException.class,
                    ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.MEMBER_GUEST_UNAVAILABLE));
        }
    }
    /** 下面的值由原会员包的 {@code MemberGuestCrypto} 产生：搬过来的旧数据要能解、旧令牌要对得上。 */
    @Test void readsWhatTheMemberPackageWrote() {
        var cipher = new GuestCredentialCrypto("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=");
        assertThat(cipher.decrypt("MAIN", "E", "S", "GUE1", "contact",
                "v1.4Dztv5mOB4/vc4FUt3m9P/YALN5dJiQKpYTpxgCjacO6bd48kvF21UyY1uw=")).isEqualTo("0912-345-678 王");
        assertThat(cipher.decrypt("MAIN", "E", "S", "GUE1", "claim-token",
                "v1.MrkOqBN1azlZnF0mAxEW/7rd8/I7l7oO1UeF1iSI5UjzcVoXDHX7UF26jitJl/36wBl88cCM/FFxGab8o4RQEgpsxDFENIE="))
                .isEqualTo("t".repeat(43));
        assertThat(GuestCredentialCrypto.hash("t".repeat(43)))
                .isEqualTo("f71df4e37b351fbe96279402e2e3eb5f916636e3e2043a5ab0ed9c677c0f2b1a");
        assertThat(cipher.requestFingerprint("MAIN", "E", "S", "MERCHANT", "USR", "A", "contact", "name", "true"))
                .isEqualTo("b949b3484281020c5f0e8f6b46a775a3da16e9d4981c0b3e3a08503b8bffe51a");
    }
    /** 空值记为长度 -1，与空串不同；期望值由改用公共组件之前的实现跑过，不得改动。 */
    @Test void missingAndEmptyValuesKeepTheirOwnStoredDigests() {
        assertThat(GuestCredentialCrypto.hash((String) null))
                .isEqualTo("ad95131bc0b799c0b1af477fb14fcf26a6a9f76079e48bf090acb7e8367bfd0e");
        assertThat(GuestCredentialCrypto.hash(""))
                .isEqualTo("df3f619804a92fdb4057192dc43dd748ea778adc52bc498ce80524c014b81119");
        assertThat(GuestCredentialCrypto.hash("王", null, "店"))
                .isEqualTo("d3c3a660131ccd83417a953b01e36005ea915d6883983ce7208e3237adcb4d2f");
        var cipher = new GuestCredentialCrypto("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=");
        assertThat(cipher.requestFingerprint())
                .isEqualTo("a8a3f6f07d35bea155cff85602b3280151d02856a12f1158976ed541161b4ee9");
        assertThat(cipher.requestFingerprint("王", null, ""))
                .isEqualTo("567e75388e806b6ecaf32ba844f49308608883a62d4a75cbd242bdc33029c075");
    }
}
