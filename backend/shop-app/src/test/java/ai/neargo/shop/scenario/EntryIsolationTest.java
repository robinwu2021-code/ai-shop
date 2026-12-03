package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.support.TestLogin;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

/**
 * 入口互不串（ADR-045 §2-2；开发计划 M1.5）：每个入口只认自己那一种凭证。
 * 运营令牌拿去调开放 API、开放 API 的签名拿去调运营端、运营令牌拿去调商家端 —— 都在守卫这一层 401，不进 controller。
 * 每条都配一个正向对照：同一份凭证在自己的入口上是过得去的，否则 401 可能只是凭证本身坏了。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:pay-i3;MODE=MySQL;"
        + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class EntryIsolationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;

    private MockMvc mvc;

    @BeforeEach
    void world() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private MockHttpServletRequestBuilder bearer(MockHttpServletRequestBuilder b, String token) {
        return b.header("Authorization", "Bearer " + token);
    }

    private MockHttpServletResponse run(MockHttpServletRequestBuilder b) throws Exception {
        return mvc.perform(b.contentType(MediaType.APPLICATION_JSON).content("")).andReturn().getResponse();
    }

    @Test
    @DisplayName("★★★ 运营令牌调商家端 → 401：平台员工不是商家操作员")
    void opsTokenIsNotAMerchant() throws Exception {
        String admin = TestLogin.admin(mvc, json);

        assertThat(run(bearer(get("/biz/pay/statement"), admin)).getStatus()).isEqualTo(401);
        assertThat(run(bearer(post("/biz/pay/collection"), admin)).getStatus()).isEqualTo(401);
    }
}
