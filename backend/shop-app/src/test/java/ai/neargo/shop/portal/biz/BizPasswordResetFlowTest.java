package ai.neargo.shop.portal.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.common.otp.OtpKeys;
import ai.neargo.shop.common.otp.OtpScenes;
import ai.neargo.shop.common.otp.service.OtpSendService.Channel;
import ai.neargo.shop.support.TestLogin;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * TDD-POS统一登录与角色权限 S-2：首次登录与忘记密码（06 号契约 §6.1）。走真实端点、安全链与账号表，码从 {@link OtpStore} 取。
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("S-2 首次登录与忘记密码")
class BizPasswordResetFlowTest {

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private OtpStore otpStore;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    @DisplayName("老板忘记密码：手机号收码设密码，旧会话失效，之后用手机号 + 新密码登录")
    void ownerResetsPasswordAndOldSessionDies() throws Exception {
        String phone = "18700290001";
        String owner = merchant(phone, "重设密码店");
        mvc().perform(get("/biz/context").header("Authorization", "Bearer " + owner)).andExpect(jsonPath("$.code").value(0));

        String code = sendCode(phone, "SMS", Channel.SMS);
        call("/biz/auth/password/reset", "{\"principal\":\"" + phone + "\",\"otp\":\"" + code
                + "\",\"newPassword\":\"Reset-pass-01\"}").andExpect(jsonPath("$.code").value(0));

        var stale = mvc().perform(get("/biz/context").header("Authorization", "Bearer " + owner)).andReturn().getResponse();
        assertThat(stale.getContentAsString()).as("重设后旧会话失效").doesNotContain("\"code\":0");

        JsonNode identities = passwordLogin(phone, "Reset-pass-01");
        assertThat(identities.path("code").asInt()).as(identities.toString()).isZero();
        assertThat(identities.path("data").path("identities").toString()).contains("OWNER");
    }

    @Test
    @DisplayName("被邀请的员工第一次登录：邮箱收码、同意条款后建帐号设密码，之后用邮箱 + 密码能匹配到员工身份")
    void invitedStaffSetsFirstPasswordByEmail() throws Exception {
        String owner = merchant("18700290002", "员工首登店");
        String email = "staff." + UUID.randomUUID().toString().substring(0, 8) + "@example.test";
        mvc().perform(post("/biz/staff").header("Authorization", "Bearer " + owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginEmail\":\"" + email + "\",\"displayName\":\"小美\"}"))
                .andExpect(jsonPath("$.code").value(0));

        // 第一次建帐号没勾条款：10400 + reason=TERMS_REQUIRED（码已用掉，要重发）
        String first = sendCode(email, "EMAIL", Channel.EMAIL);
        call("/biz/auth/password/reset", "{\"principal\":\"" + email + "\",\"otp\":\"" + first
                + "\",\"newPassword\":\"Staff-pass-01\"}")
                .andExpect(jsonPath("$.code").value(10400)).andExpect(jsonPath("$.data.reason").value("TERMS_REQUIRED"));

        // 重发要等 60 秒：测试直接把新码放进存储，等同于重发
        String code = "246810";
        otpStore.save(OtpKeys.storageKey(OtpScenes.PASSWORD_RESET, Channel.EMAIL, OtpKeys.normalize(Channel.EMAIL, email), null),
                code, java.time.Duration.ofMinutes(5));
        call("/biz/auth/password/reset", "{\"principal\":\"" + email + "\",\"otp\":\"" + code
                + "\",\"newPassword\":\"Staff-pass-01\",\"agreed\":true}").andExpect(jsonPath("$.code").value(0));

        JsonNode identities = passwordLogin(email, "Staff-pass-01");
        assertThat(identities.path("code").asInt()).as(identities.toString()).isZero();
        assertThat(identities.path("data").path("identities").toString()).as("邮箱 + 密码要匹配到员工身份").contains("STAFF");
    }

    @Test
    @DisplayName("码错拒绝（10455）；渠道与号码形态不符拒绝；没有帐号的号码回成功但不发码、设密码回 10455")
    void rejectsWrongCodeMismatchedChannelAndStrangers() throws Exception {
        String phone = "18700290003";
        merchant(phone, "错码店");
        sendCode(phone, "SMS", Channel.SMS);
        call("/biz/auth/password/reset", "{\"principal\":\"" + phone + "\",\"otp\":\"000000\",\"newPassword\":\"Whatever-01\"}")
                .andExpect(jsonPath("$.code").value(10455));

        call("/biz/auth/password/reset/otp", "{\"principal\":\"" + phone + "\",\"channel\":\"EMAIL\"}")
                .andExpect(jsonPath("$.code").value(10400));

        // 防探测：没有帐号的号码照样回成功、带重发秒数，但不发码；拿任何码去设都回与码错相同的 10455
        String stranger = "18700290004";
        var sent = json.readTree(call("/biz/auth/password/reset/otp", "{\"principal\":\"" + stranger + "\",\"channel\":\"SMS\"}")
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString());
        assertThat(sent.path("data").path("resendAfterSeconds").asInt()).isEqualTo(60);
        String key = OtpKeys.storageKey(OtpScenes.PASSWORD_RESET, Channel.SMS, stranger, null);
        assertThat(otpStore.peek(key)).as("没有帐号不发码").isEmpty();
        call("/biz/auth/password/reset", "{\"principal\":\"" + stranger + "\",\"otp\":\"123456\",\"newPassword\":\"Whatever-01\"}")
                .andExpect(jsonPath("$.code").value(10455));
    }

    @Test
    @DisplayName("商户端密码 6–32 位（2026-12-15 用户定）：重设与设密码都按这个范围，5 位、33 位被拒，6 位、32 位通过")
    void merchantPasswordIsSixToThirtyTwo() throws Exception {
        String phone = "18700290009";
        String owner = merchant(phone, "密码长度店");
        String code = sendCode(phone, "SMS", Channel.SMS);
        for (String bad : new String[]{"Ab1cd", "Ab1" + "x".repeat(30)}) {
            var r = call("/biz/auth/password/reset", "{\"principal\":\"" + phone + "\",\"otp\":\"" + code
                    + "\",\"newPassword\":\"" + bad + "\"}").andReturn().getResponse().getContentAsString();
            assertThat(r).as(bad.length() + " 位应被拒").doesNotContain("\"code\":0");
        }
        call("/biz/auth/password/reset", "{\"principal\":\"" + phone + "\",\"otp\":\"" + code
                + "\",\"newPassword\":\"Ab1cde\"}").andExpect(jsonPath("$.code").value(0));
        assertThat(passwordLogin(phone, "Ab1cde").path("code").asInt()).as("6 位能登录").isZero();

        owner = TestLogin.merchantOwner(mvc(), json, otpStore, phone); // 重设让旧会话失效，重新登录
        String thirtyTwo = "Ab1" + "y".repeat(29);
        mvc().perform(post("/biz/auth/password").header("Authorization", "Bearer " + owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"" + thirtyTwo + "\"}"))
                .andExpect(jsonPath("$.code").value(0));
        var tooLong = mvc().perform(post("/biz/auth/password").header("Authorization", "Bearer " + owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"" + thirtyTwo + "z\"}"))
                .andReturn().getResponse().getContentAsString();
        assertThat(tooLong).as("33 位应被拒").doesNotContain("\"code\":0");
    }

    // ---------------------------------------------------------------- 装配

    private String sendCode(String principal, String channel, Channel ch) throws Exception {
        call("/biz/auth/password/reset/otp", "{\"principal\":\"" + principal + "\",\"channel\":\"" + channel + "\"}")
                .andExpect(jsonPath("$.code").value(0));
        String key = OtpKeys.storageKey(OtpScenes.PASSWORD_RESET, ch, OtpKeys.normalize(ch, principal), null);
        return otpStore.peek(key).orElseThrow(() -> new AssertionError("没有为 " + principal + " 生成重设码"));
    }

    private JsonNode passwordLogin(String principal, String password) throws Exception {
        return json.readTree(call("/biz/auth/identities", "{\"grantType\":\"PASSWORD\",\"principal\":\"" + principal
                + "\",\"credential\":\"" + password + "\"}").andReturn().getResponse().getContentAsString());
    }

    private org.springframework.test.web.servlet.ResultActions call(String path, String body) throws Exception {
        return mvc().perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String merchant(String phone, String name) throws Exception {
        String user = TestLogin.consumer(mvc(), json, otpStore, phone);
        String body = mvc().perform(post("/mp/merchant/apply").header("Authorization", "Bearer " + user)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"subject\":\"INDIVIDUAL_BIZ\","
                                + "\"contactName\":\"张三\",\"contactPhone\":\"13900000000\","
                                + "\"category\":\"食品\",\"serviceScope\":\"COMMUNITY\","
                                + "\"communityNos\":[\"CM001\"]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        String applyNo = json.readTree(body).get("data").get("applyNo").asString();
        mvc().perform(post("/ops/merchant/apply/" + applyNo + "/audit")
                .header("Authorization", "Bearer " + TestLogin.admin(mvc(), json))
                .contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"));
        return TestLogin.merchantOwner(mvc(), json, otpStore, phone);
    }
}
