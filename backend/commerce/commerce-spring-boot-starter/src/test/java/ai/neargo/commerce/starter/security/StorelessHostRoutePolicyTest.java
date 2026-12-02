package ai.neargo.commerce.starter.security;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

/** TDD-pocket接口路径对齐 AC7：{@code /biz/store/<资源>/<子资源>} 的第二段不是门店号。 */
class StorelessHostRoutePolicyTest {
    private final CommerceRoutePolicy policy = new CommerceRoutePolicy(List.of(
            CommerceRoutePolicy.HostRoute.storeless("GET", "/biz/store/snapshots/(?:members|dine-menu)"),
            CommerceRoutePolicy.HostRoute.of("GET,POST", "/biz/store/[A-Za-z0-9_-]{1,64}/categories")));

    @Test
    void storelessRouteHasNoPathStore() {
        var route = policy.match("GET", "/biz/store/snapshots/members");
        assertEquals(CommerceRoutePolicy.Lane.BOOTSTRAP, route.lane());
        assertNull(route.pathStore(), "按 X-Store-No 进店，不把 snapshots 当门店号");
        assertEquals(CommerceRoutePolicy.Lane.DENY, policy.match("POST", "/biz/store/snapshots/members").lane());
    }

    @Test
    void ordinaryRouteStillCarriesPathStore() {
        assertEquals("S1", policy.match("GET", "/biz/store/S1/categories").pathStore());
    }
}
