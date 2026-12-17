package ai.neargo.shop.auth;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class PermissionVersionTest {
    private String version(String store, Set<String> points) {
        return new BizContext("M", Set.of(), Set.of(), Set.of(store), store, false,
                Map.of(), Map.of(store, points), Set.of()).permissionVersion();
    }

    @Test
    void responseTracksSelectedStoreContext() throws Exception {
        var context = new BizContext("E", Set.of(), Set.of(), Set.of("A"), "A", false,
                Map.of(), Map.of("A", Set.of(BizPerms.ORDER_CREATE)), Set.of());
        var user = LoginUser.merchant("ACCOUNT", "clerk");
        try {
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(user, null, java.util.List.of()));
            var filter = new BizContextFilter((account, store) -> context);
            for (String path : java.util.List.of("/biz/context", "/biz/order")) {
                var request = new MockHttpServletRequest("GET", path);
                request.addHeader(BizContextFilter.STORE_HEADER, "A");
                var response = new MockHttpServletResponse();
                filter.doFilter(request, response, (req, res) -> {});
                assertEquals(context.permissionVersion(), response.getHeader("X-Permission-Version"));
            }
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void changesOnlyWithStoreOrEffectiveAccess() {
        String v = version("A", Set.of("a", "b"));
        assertEquals(v, version("A", Set.of("b", "a")));
        assertNotEquals(v, version("B", Set.of("a", "b")));
        assertNotEquals(v, version("A", Set.of("a")));
        assertNotEquals(v, version("A", Set.of()));
    }
}
