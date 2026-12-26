package ai.neargo.shop.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 各用途的号码口径。登录、换号那几条是照原来散在各处的正则锁的，只准放宽。 */
class PhonesTest {

    private static final List<String> SAMPLES = List.of("", " ", "13800138000", "12600138000", "10000000000",
            "00000000000", "1380013800", "138001380001", "+8613800138000", "8613800138000", "+8612600138000",
            "0912345678", "+886912345678", "+8860912345678", "912345678", "+85291234567", "123", "12", "123456",
            "12345", "+12345678901234567890", "123456789012345678901", "138 0013 8000", "138-0013-8000",
            "1380013800a", "13800138000\n", "+", "++13800138000");

    @Test
    @DisplayName("收拢前后同一批样例结果一致")
    void sameAsTheScatteredRules() {
        for (String p : SAMPLES) {
            assertThat(Phones.isCnMobile(p)).as("大陆号 %s", p).isEqualTo(p.matches("^1[3-9]\\d{9}$"));
            assertThat(Phones.isIntl(p)).as("宽判据 %s", p).isEqualTo(p.matches("^\\+?\\d{3,20}$"));
            assertThat(Phones.loginAcceptable(p)).as("换号 %s", p).isEqualTo(p.matches("\\+?\\d{6,20}"));
            assertThat(Phones.isElevenDigits(p)).as("11 位 %s", p).isEqualTo(p.matches("\\d{11}"));
            assertThat(Phones.isCnShaped(p)).as("测试号 %s", p).isEqualTo(p.matches("1\\d{10}"));
            assertThat(Phones.withoutCnPrefix(p)).as("去区号 %s", p)
                    .isEqualTo(p.matches("[+]861[3-9]\\d{9}$") ? p.substring(3) : p);
        }
    }

    @Test
    @DisplayName("员工登录号：大陆任意 11 位，其他市场用宽判据；新录入仍看号段")
    void staffLoginKeepsLegacyNumbers() {
        for (String cn : new String[] {null, "", "CN"}) {
            assertThat(Phones.validStaffLogin("12600138000", cn)).isTrue();
            assertThat(Phones.valid("12600138000", cn)).isFalse();
            assertThat(Phones.validStaffLogin("0912345678", cn)).isFalse();
        }
        assertThat(Phones.validStaffLogin("0912345678", "TW")).isTrue();
        assertThat(Phones.valid("0912345678", "TW")).isTrue();
    }

    @Test
    @DisplayName("没填一律不合格，不抛空指针")
    void missingIsNeverValid() {
        assertThat(Phones.valid(null, null)).isFalse();
        assertThat(Phones.valid(" ", "TW")).isFalse();
        assertThat(Phones.isCnMobile(null)).isFalse();
        assertThat(Phones.isIntl(null)).isFalse();
        assertThat(Phones.loginAcceptable(null)).isFalse();
        assertThat(Phones.isElevenDigits(null)).isFalse();
        assertThat(Phones.isCnShaped(null)).isFalse();
        assertThat(Phones.validStaffLogin(null, "TW")).isFalse();
        assertThat(Phones.withoutCnPrefix(null)).isNull();
    }

    @ParameterizedTest
    @CsvSource({"0912345678,true", "+886912345678,false", "091234567,false", "0812345678,false"})
    void taiwanLocalPattern(String phone, boolean ok) {
        assertThat(phone.matches(Phones.TW_LOCAL_MOBILE)).isEqualTo(ok);
    }

    @ParameterizedTest
    @ValueSource(strings = {"+886912345678", "+8613800138000", "+1234567", "+123456789012345"})
    void e164Accepts(String phone) {
        assertThat(phone.matches(Phones.E164)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0912345678", "+0912345678", "+123456", "+1234567890123456"})
    void e164Rejects(String phone) {
        assertThat(phone.matches(Phones.E164)).isFalse();
    }
}
