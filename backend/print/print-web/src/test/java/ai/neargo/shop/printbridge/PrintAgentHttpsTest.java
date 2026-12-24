package ai.neargo.shop.printbridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import tools.jackson.databind.ObjectMapper;

import java.util.List;

/** 代理入口认不认 HTTPS：本身是，或可信网关说是。配对接口不验凭证，过了 HTTPS 检查就是 200。 */
class PrintAgentHttpsTest {
    private static final String GATEWAY = "10.0.0.8";

    @Test
    void directHttpIsRejectedAndDirectHttpsPasses() throws Exception {
        assertEquals(401, status(List.of(GATEWAY), GATEWAY, false));
        assertEquals(401, status(List.of(), "10.0.0.9", false));
        assertEquals(200, status(List.of(), "10.0.0.9", true));
    }

    @Test
    void untrustedSourceCannotClaimHttps() throws Exception {
        assertEquals(401, status(List.of(GATEWAY), "10.0.0.9", false, "https"));
        // 没配可信网关：谁写都不认，和加这项配置之前一样
        assertEquals(401, status(List.of(), GATEWAY, false, "https"));
    }

    @Test
    void trustedGatewayDecidesByTheSchemeItReports() throws Exception {
        assertEquals(200, status(List.of(GATEWAY), GATEWAY, false, "https"));
        assertEquals(200, status(List.of("10.0.0.0/28"), GATEWAY, false, "https"));
        assertEquals(401, status(List.of(GATEWAY), GATEWAY, false, "http"));
    }

    @Test
    void headerAppendedInsteadOfOverwrittenIsRejected() throws Exception {
        assertEquals(401, status(List.of(GATEWAY), GATEWAY, false, "https", "http"));
        assertEquals(401, status(List.of(GATEWAY), GATEWAY, false, "https,http"));
    }

    @Test
    void malformedGatewayStopsStartup() {
        assertThrows(IllegalArgumentException.class, () -> status(List.of("not-an-ip"), GATEWAY, true));
    }

    private static int status(List<String> trusted, String from, boolean secure, String... proto)
            throws Exception {
        var request = new MockHttpServletRequest("POST", "/device/print/v1/pair");
        request.setServletPath("/device/print/v1/pair");
        request.setRemoteAddr(from);
        request.setSecure(secure);
        for (String value : proto) request.addHeader("X-Forwarded-Proto", value);
        var response = new MockHttpServletResponse();
        new PrintAgentAuthenticationFilter(null, new ObjectMapper(), true, trusted)
                .doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }
}
