package ai.neargo.commerce.starter.security;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RetailEndRoutePolicyTest {
    @Test
    void retailUsesTheRegisteredEndCodeAndStockDuty() {
        var policy = new CommerceRoutePolicy();
        assertEquals("END_RETAIL", CommerceRoutePolicy.entitlementForEnd("END_RETAIL").orElseThrow());
        assertEquals("END_RETAIL", CommerceRoutePolicy.endCode("END_RETAIL"));
        assertArrayEquals(new String[] {"biz:stock"}, policy.entryDuties("END_RETAIL"));
        assertTrue(CommerceRoutePolicy.entitlementForEnd("END_UNKNOWN").isEmpty());
    }

    /** 餐饮端：一位店员只要用得到餐饮五项功能之一就能进，不要求全部 */
    @Test
    void foodEndIsRegisteredAndUnknownEndsStayClosed() {
        var policy = new CommerceRoutePolicy();
        assertEquals("END_FNB", CommerceRoutePolicy.entitlementForEnd("END_FNB").orElseThrow());
        assertEquals("END_FNB", CommerceRoutePolicy.endCode("END_FNB"));
        assertArrayEquals(new String[] {"biz:order:view", "biz:verify", "biz:goods", "biz:store", "biz:receive"},
                policy.entryDuties("END_FNB"));
        assertEquals(0, policy.entryDuties("END_SERVICE").length);
        assertEquals(0, policy.entryDuties(null).length);
    }
}
