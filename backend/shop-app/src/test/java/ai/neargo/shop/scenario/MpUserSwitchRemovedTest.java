package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.support.TestLogin;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

/**
 * AC13（TDD-商家端独立登录与员工帐号）：会员令牌不能再换成商家身份。
 * {@code /mp/user/switch-to-merchant} 已删除；本人资料不再回经营身份。
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("AC13 会员令牌不能换商家身份")
class MpUserSwitchRemovedTest {

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private OtpStore otpStore;

    @Test
    @DisplayName("会员令牌调切换端点：不再签发商家令牌；资料里 merchantRole 为空")
    void memberTokenCannotBecomeMerchant() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String phone = "18700461001";
        String member = TestLogin.consumer(mvc, json, otpStore, phone);

        var switched = mvc.perform(post("/mp/user/switch-to-merchant").header("Authorization", "Bearer " + member))
                .andReturn().getResponse();
        assertThat(switched.getContentAsString()).doesNotContain("btk_");
        assertThat(switched.getStatus() == 404 || !switched.getContentAsString().contains("\"code\":0")).isTrue();

        var profile = json.readTree(mvc.perform(get("/mp/user/profile").header("Authorization", "Bearer " + member))
                .andReturn().getResponse().getContentAsString());
        assertThat(profile.path("code").asInt()).isZero();
        assertThat(profile.path("data").path("merchantRole").isMissingNode()
                || profile.path("data").path("merchantRole").isNull()).isTrue();
    }
}
