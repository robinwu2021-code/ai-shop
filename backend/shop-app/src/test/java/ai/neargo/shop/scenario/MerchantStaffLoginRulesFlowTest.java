package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import ai.neargo.shop.merchant.service.OwnershipTransferService;
import ai.neargo.shop.support.MerchantApplications;
import ai.neargo.shop.support.TestLogin;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** TDD-商家端独立登录与员工帐号 AC4 / AC5 / AC15：员工号码登录的边界，与老板移转后的真实登录。 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("员工号码登录与老板移转")
class MerchantStaffLoginRulesFlowTest {

    @Autowired private OtpStore otpStore;
    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MerchantLoginService logins;
    @Autowired private OwnershipTransferService ownershipTransfer;

    @Test
    @DisplayName("AC4 员工用手机验证码登录：只列这个号码已验证的身份，没验证的那家不出现")
    void otpListsOnlyVerifiedStaffNumbers() throws Exception {
        String phone = "18700281010";
        String verified = addStaff(shop("18700281001", "号码已验证店"), phone);
        String unverified = addStaff(shop("18700281002", "号码未验证店"), phone);
        logins.setContact(loginOf(verified), "PHONE", phone, true);
        jdbc.update("UPDATE mch_login_credential SET verified_at=NULL WHERE cred_type='PHONE' AND login_no=?",
                loginOf(unverified));

        assertThat(identityNos(byOtp(phone))).contains("STAFF-" + verified).doesNotContain("STAFF-" + unverified);
    }

    @Test
    @DisplayName("AC5 员工设了密码也不能用手机＋密码登录；同一密码走员工编号可以")
    void staffPhonePasswordIsRejected() throws Exception {
        String phone = "18700281011";
        String owner = shop("18700281003", "手机密码店");
        String staff = addStaff(owner, phone);
        logins.setContact(loginOf(staff), "PHONE", phone, true);
        logins.setPassword(loginOf(staff), "test-password-2026", null, false, null);

        assertThat(identities("PASSWORD", phone, "test-password-2026", null).path("code").asInt())
                .isEqualTo(ErrorCode.PASSWORD_INVALID.code());
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT entity_no, employee_code FROM mch_account WHERE mch_account_no=?", staff);
        JsonNode byCode = identities("EMPLOYEE_PASSWORD", (String) row.get("employee_code"), "test-password-2026",
                (String) row.get("entity_no"));
        assertThat(identityNos(byCode)).containsExactly("STAFF-" + staff);
    }

    @Test
    @DisplayName("AC15 老板移转给员工：新老板用自己的手机验证码以老板身份登录；原老板不再是老板")
    void newOwnerSignsInWithHisGlobalLogin() throws Exception {
        String oldPhone = "18700281004";
        String newPhone = "18700281012";
        String owner = shop(oldPhone, "移转店");
        String entity = context(owner).path("merchantNo").asString();
        String staff = addStaff(owner, newPhone);
        String staffLogin = loginOf(staff);

        ownershipTransfer.transfer(entity, staff, "SYS:test");

        assertThat(loginOf(staff)).isNotEqualTo(staffLogin);
        assertThat(jdbc.queryForObject("SELECT owner_login_no FROM mch_entity WHERE entity_no=?", String.class, entity))
                .isEqualTo(loginOf(staff));
        assertThat(jdbc.queryForObject("SELECT status FROM mch_login WHERE login_no=?", String.class, staffLogin))
                .isEqualTo("DISABLED");

        JsonNode listed = byOtp(newPhone);
        assertThat(identityNos(listed)).containsExactly("OWNER");
        JsonNode mine = context(enter(listed, "OWNER"));
        assertThat(mine.path("merchantNo").asString()).isEqualTo(entity);
        assertThat(mine.path("perms").toString()).contains("*");

        assertThat(identityNos(byOtp(oldPhone))).doesNotContain("OWNER").hasSize(1);
        // 移转前就登录着的旧会话也立刻降权
        assertThat(context(owner).path("perms").toString()).doesNotContain("\"*\"");
    }

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    /** @return 老板令牌 */
    private String shop(String phone, String name) throws Exception {
        String token = TestLogin.merchantOwner(mvc(), json, otpStore, phone);
        String applied = MerchantApplications.submit(mvc(), json, token, "{\"name\":\"" + name
                + "\",\"subject\":\"INDIVIDUAL_BIZ\",\"contactName\":\"张三\",\"contactPhone\":\"13900000000\","
                + "\"category\":\"食品\",\"serviceScope\":\"COMMUNITY\",\"communityNos\":[\"CM001\"]}");
        String applyNo = json.readTree(applied).path("data").path("applyNo").asString();
        mvc().perform(post("/ops/merchant/apply/" + applyNo + "/audit")
                .header("Authorization", "Bearer " + TestLogin.admin(mvc(), json))
                .contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"));
        return TestLogin.merchantOwner(mvc(), json, otpStore, phone);
    }

    private String addStaff(String ownerToken, String phone) throws Exception {
        JsonNode r = postJson("/biz/staff", ownerToken, "{\"loginPhone\":\"" + phone + "\"}");
        assertThat(r.path("code").asInt()).as(r.toString()).isZero();
        return r.path("data").path("mchAccountNo").asString();
    }

    private String loginOf(String accountNo) {
        return jdbc.queryForObject("SELECT login_no FROM mch_account WHERE mch_account_no=?", String.class, accountNo);
    }

    private JsonNode byOtp(String phone) throws Exception {
        mvc().perform(post("/biz/auth/otp/send").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone\":\"" + phone + "\"}"));
        return identities("PHONE_OTP", phone, otpStore.peek(phone).orElseThrow(), null);
    }

    private JsonNode identities(String grant, String principal, String credential, String companyCode) throws Exception {
        return postJson("/biz/auth/identities", null, "{\"grantType\":\"" + grant + "\",\"principal\":\"" + principal
                + "\",\"credential\":\"" + credential + "\",\"agreed\":true"
                + (companyCode == null ? "" : ",\"companyCode\":\"" + companyCode + "\"") + "}");
    }

    private static List<String> identityNos(JsonNode listed) {
        assertThat(listed.path("code").asInt()).as(listed.toString()).isZero();
        List<String> nos = new ArrayList<>();
        listed.path("data").path("identities").forEach(i -> nos.add(i.path("identityNo").asString()));
        return nos;
    }

    private String enter(JsonNode listed, String identityNo) throws Exception {
        JsonNode r = postJson("/biz/auth/identities/enter", null, "{\"ticket\":\""
                + listed.path("data").path("ticket").asString() + "\",\"identityNo\":\"" + identityNo + "\"}");
        assertThat(r.path("code").asInt()).as(r.toString()).isZero();
        return r.path("data").path("token").asString();
    }

    private JsonNode context(String token) throws Exception {
        return json.readTree(mvc().perform(get("/biz/context").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString()).path("data");
    }

    private JsonNode postJson(String path, String token, String body) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON).content(body);
        if (token != null) request.header("Authorization", "Bearer " + token);
        return json.readTree(mvc().perform(request).andReturn().getResponse().getContentAsString());
    }
}
