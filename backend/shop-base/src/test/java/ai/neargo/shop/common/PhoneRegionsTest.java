package ai.neargo.shop.common;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/** 号码 → E.164：短信路由只看这个结果的区号前缀（TDD-短信按号码区号路由 AC4） */
class PhoneRegionsTest {

    @Test void taiwanLocalAndInternationalWritingsNormaliseTheSame() {
        for (String phone : new String[]{"0912345678", "0912-345-678", "+886912345678", "+886 912 345 678"}) {
            assertEquals(Optional.of("+886912345678"), PhoneRegions.e164(phone), phone);
        }
    }

    @Test void mainlandElevenDigitsGetPlus86() {
        assertEquals(Optional.of("+8613800138000"), PhoneRegions.e164("13800138000"));
        assertEquals(Optional.of("+8613800138000"), PhoneRegions.e164("+8613800138000"));
    }

    @Test void otherInternationalNumbersAreKeptAndUnknownWritingsAreEmpty() {
        assertEquals(Optional.of("+6591234567"), PhoneRegions.e164("+65 9123-4567"));
        for (String phone : new String[]{null, "", "091234567", "12345", "not a phone", "+0123456789"}) {
            assertTrue(PhoneRegions.e164(phone).isEmpty(), String.valueOf(phone));
        }
    }
}
