package ai.neargo.shop.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** TDD-免登录查询按IP限流 AC5：一个环境变量关掉全部限流。 */
@SpringBootTest(properties = {"SHOP_RATE_LIMIT_ENABLED=false", "SHOP_RATE_LIMIT_BEAUTY_STAFF=1"})
@ActiveProfiles("test")
@DisplayName("网关 · 限流关掉")
class PathRateLimitOffTest {

    @Autowired
    WebApplicationContext context;

    @Test
    @DisplayName("★★ 关掉之后同一个 IP 连着查不会被拒")
    void nothingIsRefused() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
        for (int i = 0; i < 5; i++) {
            assertThat(mvc.perform(MockMvcRequestBuilders.get("/mp/x/beauty/staff/list")
                    .header("X-Real-IP", "203.0.113.78")).andReturn().getResponse().getContentAsString())
                    .doesNotContain("10429");
        }
    }
}
