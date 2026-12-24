package ai.neargo.shop.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.ratelimit.InMemoryRateLimiter;
import ai.neargo.shop.gateway.core.config.GatewayProperties;
import ai.neargo.shop.gateway.core.security.GatewayErrorWriter;
import ai.neargo.shop.gateway.core.security.PathRateLimitFilter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/** TDD-免登录查询按IP限流 AC1–AC4：计数、伪造转发头、认不出客户端。 */
@DisplayName("网关 · 按路径与 IP 限流")
class PathRateLimitFilterTest {

    private static final String LIMITED = "/mp/x/beauty/staff/list";
    private static final String EDGE = "192.168.3.166";

    private final MovingClock clock = new MovingClock();
    private PathRateLimitFilter filter;

    @BeforeEach
    void setUp() {
        filter = new PathRateLimitFilter(List.of(new GatewayProperties.Rule(LIMITED, 2, Duration.ofMinutes(1)),
                new GatewayProperties.Rule("/mp/x/beauty/availability/list", 2, Duration.ofMinutes(1))),
                new InMemoryRateLimiter(clock), new GatewayErrorWriter(JsonMapper.builder().build()));
    }

    @Test
    @DisplayName("★★★ 同一个 IP 一分钟内第三次回 10429，不往后走；窗口滑过又能查")
    void thirdRequestWithinTheWindowIsRefused() throws Exception {
        assertThat(passes(LIMITED, EDGE, "203.0.113.5", null)).isTrue();
        assertThat(passes(LIMITED, EDGE, "203.0.113.5", null)).isTrue();
        assertThat(passes(LIMITED, EDGE, "203.0.113.5", null)).isFalse();
        clock.advance(Duration.ofSeconds(61));
        assertThat(passes(LIMITED, EDGE, "203.0.113.5", null)).isTrue();
    }

    @Test
    @DisplayName("★★ 别的 IP、别的受限地址各算各的；没列的地址不限")
    void eachAddressAndEachPathHasItsOwnQuota() throws Exception {
        exhaust("203.0.113.5");
        assertThat(passes(LIMITED, EDGE, "203.0.113.6", null)).isTrue();
        assertThat(passes("/mp/x/beauty/availability/list", EDGE, "203.0.113.5", null)).isTrue();
        for (int i = 0; i < 10; i++) {
            assertThat(passes("/mp/x/beauty/store/get", EDGE, "203.0.113.5", null)).isTrue();
        }
    }

    @Test
    @DisplayName("★★★ 每次换一个 X-Forwarded-For 不会多出额度")
    void forgedForwardedForDoesNotBuyMoreQuota() throws Exception {
        assertThat(passes(LIMITED, EDGE, "203.0.113.5", "6.6.6.1")).isTrue();
        assertThat(passes(LIMITED, EDGE, "203.0.113.5", "6.6.6.2, 203.0.113.5")).isTrue();
        assertThat(passes(LIMITED, EDGE, "203.0.113.5", "6.6.6.3")).isFalse();
    }

    @Test
    @DisplayName("★★★ 从公网直连应用时自带的 X-Real-IP 不算，按对端地址计")
    void directClientCannotForgeRealIp() throws Exception {
        assertThat(passes(LIMITED, "198.51.100.7", "1.1.1.1", null)).isTrue();
        assertThat(passes(LIMITED, "198.51.100.7", "1.1.1.2", null)).isTrue();
        assertThat(passes(LIMITED, "198.51.100.7", "1.1.1.3", null)).isFalse();
    }

    @Test
    @DisplayName("★★★ 反代没写 X-Real-IP，或写的还是内网地址：不把所有人算成同一个 IP，放行")
    void requestsWithoutAClientAddressDoNotShareOneQuota() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertThat(passes(LIMITED, EDGE, null, "6.6.6.6")).isTrue();
            assertThat(passes(LIMITED, "127.0.0.1", "192.168.3.201", null)).isTrue();
        }
    }

    @Test
    @DisplayName("★★ 换写法绕不过去：地址编码、HEAD 都算同一份")
    void encodedPathAndHeadShareTheQuota() throws Exception {
        exhaust("203.0.113.5");
        assertThat(passes("/mp/x/beauty/staff/lis%74", EDGE, "203.0.113.5", null)).isFalse();
        MockHttpServletRequest head = request("HEAD", LIMITED, EDGE, "203.0.113.5", null);
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(head, new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).isNull();
    }

    private void exhaust(String ip) throws Exception {
        passes(LIMITED, EDGE, ip, null);
        passes(LIMITED, EDGE, ip, null);
        assertThat(passes(LIMITED, EDGE, ip, null)).isFalse();
    }

    private boolean passes(String path, String remote, String realIp, String forwardedFor) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request("GET", path, remote, realIp, forwardedFor), response, chain);
        if (chain.getRequest() != null) {
            return true;
        }
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).contains("\"code\":10429");
        return false;
    }

    private static MockHttpServletRequest request(String method, String path, String remote, String realIp,
                                                  String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr(remote);
        if (realIp != null) {
            request.addHeader("X-Real-IP", realIp);
        }
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        return request;
    }

    private static final class MovingClock extends Clock {
        private Instant now = Instant.parse("2026-12-24T00:00:00Z");

        void advance(Duration step) {
            now = now.plus(step);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
