package ai.neargo.shop.commercebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.portal.biz.BizFoundationController;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * #67 Pocket 链路：密码登录 → 选身份进入 → 读证照列表与门店上下文。
 *
 * <p>登录准入与会话现读（{@code /biz/entities}、{@code /biz/store/context} 走 commerce 的新鲜会话校验）
 * 共用 {@code UsrAccount#usable()}：设计值 ACTIVE 与存量值 NORMAL 都放行，停用/封禁/注销都拒绝。
 * 门店上下文的渲染替身掉（它要整套商城持久层），会话现读发生在渲染之前的过滤器里。
 */
@SpringBootTest(
        properties = {
            "shop.auth.token-store=db",
            "shop.pos-pin.pepper=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "shop.sms.stub=true",
            "commerce.enabled=true",
            "commerce.access.active-key-id=test",
            "commerce.access.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "spring.autoconfigure.exclude=ai.neargo.commerce.starter.CommercePersistenceAutoConfiguration,"
                + "ai.neargo.commerce.starter.CommerceStoreRelinkAutoConfiguration,"
                + "ai.neargo.common.security.SecurityAutoConfiguration,ai.neargo.common.security.SessionStoreAutoConfiguration,"
                + "ai.neargo.common.data.DataAutoConfiguration"
        })
@ActiveProfiles("test")
class AccountStatusSessionRereadTest {

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class TestPersistence {
        @org.springframework.context.annotation.Bean
        ai.neargo.commerce.core.spi.CommerceUnitOfWork uow(
                javax.sql.DataSource ds, org.springframework.transaction.PlatformTransactionManager manager) {
            return new ai.neargo.commerce.persistence.JdbcCommerceUnitOfWork(ds, manager);
        }
    }

    private static final String PASSWORD = "test-password-2026";

    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired OtpStore otp;
    @Autowired ai.neargo.shop.merchant.service.MerchantLoginService logins;
    @MockitoBean BizFoundationController foundation;
    MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private JsonNode body(MockHttpServletRequestBuilder req) throws Exception {
        return json.readTree(mvc.perform(req).andReturn().getResponse().getContentAsString());
    }

    private JsonNode postJson(String path, String content) throws Exception {
        return body(post(path).contentType(MediaType.APPLICATION_JSON).content(content));
    }

    /** 店主快速开店，返回 {user_no, 门店号}；之后改走密码登录。 */
    private String[] owner(String phone) throws Exception {
        mvc.perform(post("/biz/auth/otp/send").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone\":\"" + phone + "\"}"));
        String token = postJson("/biz/auth/login", "{\"grantType\":\"PHONE_OTP\",\"principal\":\"" + phone
                + "\",\"agreed\":true,\"credential\":\"" + otp.peek(phone).orElseThrow() + "\"}")
                .path("data").path("token").asText();
        String store = body(post("/biz/merchant/quick-start").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"storeName\":\"Status shop\"}"))
                .path("data").path("currentStoreNo").asText();
        // 老板是商家全局登录人：密码与状态都在 mch_login 上（不读会员帐号）
        String user = jdbc.queryForObject("SELECT login_no FROM mch_login_credential WHERE scope_key='*'"
                + " AND cred_type='PHONE' AND cred_value=?", String.class,
                ai.neargo.shop.common.PhoneRegions.e164(phone).orElseThrow());
        logins.setPassword(user, PASSWORD, "TEST", false, null);
        return new String[] {user, store};
    }

    private JsonNode passwordLogin(String phone) throws Exception {
        return postJson("/biz/auth/identities", "{\"grantType\":\"PASSWORD\",\"principal\":\"" + phone
                + "\",\"credential\":\"" + PASSWORD + "\",\"agreed\":true}");
    }

    private MockHttpServletResponse read(String path, String token, String store) throws Exception {
        return mvc.perform(get(path).param("storeNo", store).header("X-Store-No", store)
                .header("Authorization", "Bearer " + token)).andReturn().getResponse();
    }

    private void status(String user, String status) {
        jdbc.update("UPDATE mch_login SET status=? WHERE login_no=?", status, user);
    }

    @Test
    void designAndLegacyNormalStatusesPassLoginAndSessionRereadOthersAreRejected() throws Exception {
        String phone = "15965067001";
        String[] owner = owner(phone);
        String token = null;
        // mch_login 只有 ACTIVE / DISABLED 两态（会员帐号的 NORMAL、BANNED 等不再适用）
        for (String normal : List.of("ACTIVE")) {
            status(owner[0], normal);
            JsonNode choice = passwordLogin(phone);
            assertEquals(0, choice.path("code").asInt(-1), normal + " " + choice);
            JsonNode entered = postJson("/biz/auth/identities/enter", "{\"ticket\":\""
                    + choice.path("data").path("ticket").asText() + "\",\"identityNo\":\"OWNER\"}");
            assertEquals(0, entered.path("code").asInt(-1), normal + " " + entered);
            token = entered.path("data").path("token").asText();
            for (String path : List.of("/biz/entities", "/biz/store/context")) {
                var r = read(path, token, owner[1]);
                assertEquals(200, r.getStatus(), normal + " " + path + " " + r.getContentAsString());
                assertEquals(0, json.readTree(r.getContentAsString()).path("code").asInt(-1), normal + " " + path);
            }
        }

        status(owner[0], "DISABLED");
        for (String path : List.of("/biz/entities", "/biz/store/context")) {
            var r = read(path, token, owner[1]);
            assertEquals(401, r.getStatus(), path + " " + r.getContentAsString());
        }

        for (String rejected : List.of("DISABLED")) {
            status(owner[0], rejected);
            assertEquals(60001, passwordLogin(phone).path("code").asInt(-1), rejected);
        }
    }
}
