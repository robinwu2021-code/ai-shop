package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.common.otp.OtpKeys;
import ai.neargo.shop.common.otp.OtpScenes;
import ai.neargo.shop.common.otp.service.OtpSendService.Channel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 没登录发登录验证码：能登录、不透露注册与否、有上限、开关默认关。 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:login-otp-send;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.auth.otp.login-send-enabled=true",
        "shop.auth.otp.login-send-numbers-per-ip-hourly=2"
})
@ActiveProfiles("test")
@DisplayName("没登录发登录验证码")
class LoginOtpSendFlowTest {
    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper json;
    @Autowired OtpStore codes;

    private JsonNode call(String path, String body) throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
        return json.readTree(mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse().getContentAsString());
    }

    private JsonNode send(String phone) throws Exception {
        return call("/mp/user/login-otp/send", "{\"phone\":\"" + phone + "\"}");
    }

    @Test
    void anonymousCustomerLogsInWithTheCodeAndTheReplyNeverTellsWhetherTheNumberIsRegistered() throws Exception {
        String phone = "13900008101";
        JsonNode first = send(phone);
        assertThat(first.path("code").asInt()).isZero();
        assertThat(first.path("data").isMissingNode() || first.path("data").isNull()).isTrue();

        String code = codes.peek(OtpKeys.storageKey(OtpScenes.LOGIN, Channel.SMS, phone, null)).orElseThrow();
        JsonNode login = call("/mp/user/login", "{\"grantType\":\"PHONE_OTP\",\"principal\":\"" + phone
                + "\",\"credential\":\"" + code + "\",\"agreed\":true}");
        assertThat(login.path("code").asInt()).as("%s", login).isZero();
        assertThat(login.path("data").path("token").asString()).isNotBlank();

        JsonNode registered = send(phone);
        JsonNode unknown = send("13900008102");
        assertThat(registered.path("code")).isEqualTo(unknown.path("code"));
        assertThat(registered.path("data")).isEqualTo(unknown.path("data"));

        assertThat(send("13900008103").path("code").asInt()).as("第三个不同号码").isEqualTo(10429);
        assertThat(send("").path("code").asInt()).isEqualTo(10400);
    }

    @Test
    void theOldEndpointStillNeedsLogin() throws Exception {
        assertThat(call("/mp/user/otp/send", "{\"phone\":\"13900008104\"}").path("code").asInt()).isEqualTo(10401);
    }
}
