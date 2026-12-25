package ai.neargo.shop.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.gateway.core.config.GatewayProperties;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** TDD-免登录查询按IP限流 AC5、AC6：随包的 application.yml 真的挂上了美业接口，并且装在真实的认证链上。 */
@SpringBootTest(properties = {"SHOP_RATE_LIMIT_BEAUTY_STAFF=2"})
@ActiveProfiles("test")
@DisplayName("网关 · 限流装进认证链")
class PathRateLimitFlowTest {

    private static final String LIMITED = "/mp/x/beauty/staff/list";

    @Autowired
    WebApplicationContext context;
    @Autowired
    GatewayProperties properties;

    @Test
    @DisplayName("★★ 默认是三个免登录查询一分钟 60 次、顾客付服务单 20 次、兑换服务单码 10 次，单条可用环境变量改")
    void onlyTheListedBeautyPathsAreLimitedByDefault() {
        assertThat(properties.getRateLimit().isEnabled()).isTrue();
        assertThat(properties.getRateLimit().getRules()).containsExactly(
                new GatewayProperties.Rule("/mp/x/beauty/availability/list", 60, Duration.ofMinutes(1)),
                new GatewayProperties.Rule(LIMITED, 2, Duration.ofMinutes(1)),
                new GatewayProperties.Rule("/mp/x/beauty/service/list", 60, Duration.ofMinutes(1)),
                new GatewayProperties.Rule("/mp/x/beauty/work-order/pay", 20, Duration.ofMinutes(1)),
                new GatewayProperties.Rule("/mp/x/beauty/work-order-pass/redeem", 10, Duration.ofMinutes(1)));
    }

    @Test
    @DisplayName("★★★ 经真实的 C 端链：超限回 10429 并带跨域头；预检不计数；别的地址不受影响")
    void refusesOnTheRealChain() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
        for (int i = 0; i < 5; i++) {
            send(mvc, MockMvcRequestBuilders.options(LIMITED).header("Access-Control-Request-Method", "GET"));
        }
        assertThat(send(mvc, MockMvcRequestBuilders.get(LIMITED)).getContentAsString()).doesNotContain("10429");
        assertThat(send(mvc, MockMvcRequestBuilders.get(LIMITED)).getContentAsString()).doesNotContain("10429");
        MockHttpServletResponse refused = send(mvc, MockMvcRequestBuilders.get(LIMITED));
        assertThat(refused.getStatus()).isEqualTo(200);
        assertThat(refused.getContentAsString()).contains("\"code\":10429").contains("操作太频繁");
        assertThat(refused.getHeader("Access-Control-Allow-Origin")).isNotNull();
        for (int i = 0; i < 5; i++) {
            assertThat(send(mvc, MockMvcRequestBuilders.get("/mp/x/beauty/store/get")).getContentAsString())
                    .doesNotContain("10429");
        }
    }

    private static MockHttpServletResponse send(MockMvc mvc, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Real-IP", "203.0.113.77").header("Origin", "http://localhost:5173"))
                .andReturn().getResponse();
    }
}
