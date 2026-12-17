package ai.neargo.shop.portal.biz;

import ai.neargo.shop.support.MerchantApplications;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.merchant.service.DeviceBindingService;
import ai.neargo.shop.merchant.service.StoreLoginCodes;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 19 号方案 v3「门店型帐号」I9–I13：员工没有手机号和 Email，老板发临时密码，员工首次登录自己改密。
 *
 * <p>限流计数在进程内存里、跨用例共享：每个用例用自己的手机号段、设备号与来源 IP。
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("门店型员工帐号")
class StoreOnlyStaffFlowTest {

    private static final String OWNER_PWD = "Owner-pass-15";
    private static final String TEMP = "[2-9a-km-np-z]{10}";

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private OtpStore otpStore;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MerchantLoginService logins;
    @Autowired private StoreLoginCodes loginCodes;
    @Autowired private DeviceBindingService devices;
    @Autowired private ai.neargo.shop.merchant.service.impl.StaffDefaultPassword defaults;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    /** 一个主体：老板设了密码；设备绑在第一家店；第二家店有自己的门店代码 */
    private record Shop(String owner, String ownerUser, String ownerNo, String entity, String store, String loginCode,
                        String second, String device, String deviceToken, String prefix) {}

    private Shop shop(String prefix) throws Exception {
        String ownerPhone = prefix + "1";
        String owner = merchant(ownerPhone, "门店型" + prefix.substring(7));
        String store = data(mvc().perform(get("/biz/store/list").header("Authorization", "Bearer " + owner))
                .andReturn().getResponse().getContentAsString()).get(0).get("storeNo").asString();
        JsonNode ctx = contextAt(owner, store);
        String entity = ctx.get("merchantNo").asString();
        String ownerUser = ctx.get("userNo").asString();
        logins.setPassword(ownerUser, OWNER_PWD, null, false, null);
        String second = "SO" + System.nanoTime() % 1_000_000_000L;
        jdbc.update("INSERT INTO mch_store(tenant_no, store_no, entity_no, name, status, is_default)"
                + " VALUES('MAIN', ?, ?, '第二家店', 'ACTIVE', 0)", second, entity);
        loginCodes.ensure(second).orElseThrow();
        String device = "DEV-" + prefix;
        String token = devices.bind(LoginUser.merchantByUser(ownerUser, null), device, "K-" + prefix, entity, store, true);
        return new Shop(owner, ownerUser, ctx.get("staffNo").asString(), entity, store, ctx.get("loginCode").asString(),
                second, device, token, prefix);
    }

    /** 新建门店型员工，返回 A7 的 data（含只此一次的临时密码） */
    private JsonNode addStoreOnly(Shop s, String name, String store, String role) throws Exception {
        JsonNode r = send(post("/biz/staff").header("Authorization", "Bearer " + s.owner()).header("X-Store-No", s.store()),
                json.writeValueAsString(Map.of("accountKind", "STORE_ONLY", "displayName", name,
                        "storeNo", store, "role", role)), "10.15.0.1");
        assertThat(r.path("code").asInt()).as(r.toString()).isZero();
        return r.get("data");
    }

    // ---------------------------------------------------------------- I9

    @Test
    @DisplayName("I9 建门店型员工：返回临时密码与过期时间；STAFF 帐号只有一条密码凭证；不能带手机或 Email")
    void createStoreOnly() throws Exception {
        Shop s = shop("1870045001");
        JsonNode staff = addStoreOnly(s, "阿明", s.store(), "CLERK");
        assertThat(staff.get("tempPassword").asString()).matches(TEMP);
        assertThat(staff.get("tempPasswordExpiresAt").isNull()).isFalse();
        assertThat(staff.get("accountKind").asString()).isEqualTo("STORE_ONLY");
        assertThat(staff.get("pwdChangeRequired").asBoolean()).isTrue();
        assertThat(staff.get("employeeCode").asString()).isEqualTo("1002");
        assertThat(staff.get("roles").get(0).get("role").asString()).isEqualTo("CLERK");

        String no = staff.get("mchAccountNo").asString();
        // 员工登录人只属于本主体，不是会员帐号（TDD-商家端独立登录与员工帐号）
        String person = jdbc.queryForObject("SELECT login_no FROM mch_account WHERE mch_account_no=?", String.class, no);
        Map<String, Object> login = jdbc.queryForMap("SELECT scope_entity_no, origin, pwd_set_by FROM mch_login"
                + " WHERE login_no=?", person);
        assertThat(login.get("scope_entity_no")).isEqualTo(s.entity());
        assertThat(login.get("origin")).isEqualTo("STAFF");
        assertThat(login.get("pwd_set_by")).isEqualTo(s.ownerNo());
        assertThat(jdbc.queryForList("SELECT cred_type FROM mch_login_credential WHERE login_no=?", String.class, person))
                .containsExactly("PASSWORD");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM usr_account WHERE user_no=?", Integer.class, person)).isZero();

        // 列表里也看得到类型与「待改密碼」；不回显临时密码
        JsonNode list = call(get("/biz/staff"), s.owner(), s.store());
        JsonNode listed = null;
        for (JsonNode n : list.get("data")) if (no.equals(n.get("mchAccountNo").asString())) listed = n;
        assertThat(listed).isNotNull();
        assertThat(listed.get("accountKind").asString()).isEqualTo("STORE_ONLY");
        assertThat(listed.has("tempPassword")).isFalse();

        JsonNode withPhone = send(post("/biz/staff").header("Authorization", "Bearer " + s.owner()),
                json.writeValueAsString(Map.of("accountKind", "STORE_ONLY", "loginPhone", s.prefix() + "9",
                        "storeNo", s.store(), "role", "CLERK")), "10.15.0.1");
        assertThat(withPhone.path("code").asInt()).isEqualTo(10400);
        JsonNode noStore = send(post("/biz/staff").header("Authorization", "Bearer " + s.owner()),
                json.writeValueAsString(Map.of("accountKind", "STORE_ONLY", "role", "CLERK")), "10.15.0.1");
        assertThat(noStore.path("code").asInt()).isEqualTo(10400);
    }

    // ---------------------------------------------------------------- I10

    @Test
    @DisplayName("I10 临时密码登录：票据要求改密；不带新密码 10476；改密后进入；临时密码随即失效")
    void firstLoginChangesPassword() throws Exception {
        Shop s = shop("1870045002");
        JsonNode staff = addStoreOnly(s, "小芬", s.store(), "CLERK");
        String code = staff.get("employeeCode").asString();
        String temp = staff.get("tempPassword").asString();

        JsonNode r = storeLogin(s, code, temp, "10.15.2.1");
        assertThat(r.path("code").asInt()).as(r.toString()).isZero();
        JsonNode choice = r.get("data");
        assertThat(choice.get("mustChangePassword").asBoolean()).isTrue();

        assertThat(enter(choice, null).path("code").asInt()).isEqualTo(10476);
        assertThat(enter(choice, "short").path("code").asInt()).isEqualTo(10400);
        JsonNode same = enter(choice, temp);
        assertThat(same.path("code").asInt()).isEqualTo(10400);
        assertThat(same.path("data").path("reason").asString()).isEqualTo("SAME_AS_TEMP_PASSWORD");

        JsonNode entered = enter(choice, "Fen-own-pass-1");
        assertThat(entered.path("code").asInt()).as(entered.toString()).isZero();
        String token = entered.get("data").get("token").asString();
        assertThat(contextAt(token, s.store()).get("employeeCode").asString()).isEqualTo(code);
        assertThat(jdbc.queryForMap("SELECT l.pwd_change_required, l.temp_pwd_expires_at FROM mch_login l"
                        + " JOIN mch_account a ON a.login_no=l.login_no WHERE a.mch_account_no=?",
                staff.get("mchAccountNo").asString()))
                .containsEntry("temp_pwd_expires_at", null)
                .satisfies(m -> assertThat(((Number) m.get("pwd_change_required")).intValue()).isZero());

        assertThat(storeLogin(s, code, temp, "10.15.2.1").path("code").asInt()).isEqualTo(10456);
        JsonNode again = storeLogin(s, code, "Fen-own-pass-1", "10.15.2.1");
        assertThat(again.path("code").asInt()).isZero();
        assertThat(again.get("data").get("mustChangePassword").asBoolean()).isFalse();
    }

    // ---------------------------------------------------------------- I11

    @Test
    @DisplayName("I11 临时密码过 24 小时 10456（审计 TEMP_PASSWORD_EXPIRED）；重发后可用、旧的失效、旧会话被登出；同键重放同一个")
    void expiredAndReissued() throws Exception {
        Shop s = shop("1870045003");
        JsonNode staff = addStoreOnly(s, "阿德", s.store(), "CLERK");
        String no = staff.get("mchAccountNo").asString();
        String code = staff.get("employeeCode").asString();
        String first = staff.get("tempPassword").asString();

        // 先让他进来一次，留下一个会话
        JsonNode entered = enter(storeLogin(s, code, first, "10.15.3.1").get("data"), "De-own-pass-1");
        String session = entered.get("data").get("token").asString();
        assertThat(callStatus(get("/biz/context"), session, s.store())).isEqualTo(0);

        JsonNode reissued = reissue(s.owner(), s.store(), no, "RE-1");
        assertThat(reissued.path("code").asInt()).as(reissued.toString()).isZero();
        String second = reissued.get("data").get("tempPassword").asString();
        assertThat(second).matches(TEMP).isNotEqualTo(first);
        assertThat(reissue(s.owner(), s.store(), no, "RE-1").get("data").get("tempPassword").asString())
                .as("同键 10 分钟内重放").isEqualTo(second);
        assertThat(callStatus(get("/biz/context"), session, s.store())).as("旧会话被登出").isNotEqualTo(0);
        assertThat(storeLogin(s, code, "De-own-pass-1", "10.15.3.1").path("code").asInt()).as("自己设的密码也被换掉")
                .isEqualTo(10456);
        assertThat(jdbc.queryForList("SELECT detail FROM sys_audit_log WHERE target LIKE ?",
                String.class, "%" + no + "%").toString()).doesNotContain(second);

        // 过期：把过期时间拨回去
        jdbc.update("UPDATE mch_login SET temp_pwd_expires_at=? WHERE login_no=(SELECT login_no FROM mch_account"
                + " WHERE mch_account_no=?)", java.sql.Timestamp.valueOf(java.time.LocalDateTime.now().minusMinutes(1)), no);
        assertThat(storeLogin(s, code, second, "10.15.3.2").path("code").asInt()).isEqualTo(10456);
        assertThat(jdbc.queryForObject("SELECT reason FROM mch_login_log WHERE mch_account_no=? AND success=0"
                + " ORDER BY id DESC LIMIT 1", String.class, no)).isEqualTo("TEMP_PASSWORD_EXPIRED");

        String third = reissue(s.owner(), s.store(), no, "RE-2").get("data").get("tempPassword").asString();
        assertThat(storeLogin(s, code, second, "10.15.3.3").path("code").asInt()).as("旧临时密码失效").isEqualTo(10456);
        JsonNode ok = storeLogin(s, code, third, "10.15.3.3");
        assertThat(ok.path("code").asInt()).as(ok.toString()).isZero();
        assertThat(ok.get("data").get("mustChangePassword").asBoolean()).isTrue();
    }

    // ---------------------------------------------------------------- I12

    @Test
    @DisplayName("I12 店长重发：本店收银员（门店型或联络型）可以；另一位店长、老板、别家门店员工不可以；店员没有这个权限")
    void managerReissues() throws Exception {
        Shop s = shop("1870045004");
        JsonNode manager = addStoreOnly(s, "店长甲", s.store(), "MANAGER");
        JsonNode otherManager = addStoreOnly(s, "店长乙", s.store(), "MANAGER");
        JsonNode clerk = addStoreOnly(s, "收银丙", s.store(), "CLERK");
        JsonNode farClerk = addStoreOnly(s, "收银丁", s.second(), "CLERK");
        String contactClerk = addContactStaff(s, s.prefix() + "5", s.store(), "CLERK");

        String mgr = sessionOf(s, manager, "Mgr-own-pass-1", "10.15.4.1");
        JsonNode ok = reissue(mgr, s.store(), clerk.get("mchAccountNo").asString(), "M-1");
        assertThat(ok.path("code").asInt()).as(ok.toString()).isZero();
        assertThat(ok.get("data").get("tempPassword").asString()).matches(TEMP);
        assertThat(jdbc.queryForObject("SELECT l.pwd_set_by FROM mch_login l JOIN mch_account a ON a.login_no=l.login_no"
                + " WHERE a.mch_account_no=?", String.class, clerk.get("mchAccountNo").asString()))
                .isEqualTo(manager.get("mchAccountNo").asString());

        JsonNode peer = reissue(mgr, s.store(), otherManager.get("mchAccountNo").asString(), "M-2");
        assertThat(peer.path("code").asInt()).isEqualTo(70006);
        assertThat(peer.path("data").path("reason").asString()).isEqualTo("TARGET_NOT_MANAGEABLE");
        assertThat(reissue(mgr, s.store(), s.ownerNo(), "M-3").path("code").asInt()).isNotZero();
        // 范围放宽到本店非店长员工（表结构方案 §13-②）：联络型店员也能重发
        assertThat(reissue(mgr, s.store(), contactClerk, "M-4").path("code").asInt()).isZero();
        assertThat(reissue(mgr, s.store(), farClerk.get("mchAccountNo").asString(), "M-5").path("code").asInt())
                .isEqualTo(70006);

        String clerkSession = sessionOf(s, clerk, "Clerk-own-pass-1", "10.15.4.2", ok.get("data").get("tempPassword").asString());
        assertThat(reissue(clerkSession, s.store(), farClerk.get("mchAccountNo").asString(), "C-1").path("code").asInt())
                .as("店员没有 biz:staff:pwd-reset").isEqualTo(70006);
        // 老板可以给店长发
        assertThat(reissue(s.owner(), s.store(), otherManager.get("mchAccountNo").asString(), "O-1").path("code").asInt())
                .isZero();
    }

    // ---------------------------------------------------------------- I13

    @Test
    @DisplayName("I13 补手机号：本主体没人用时验证后转联络型、密码不变；本主体已占用 70105；会员手机不相干；员工不是会员")
    void addContact() throws Exception {
        Shop s = shop("1870045005");
        JsonNode staff = addStoreOnly(s, "阿华", s.store(), "CLERK");
        String no = staff.get("mchAccountNo").asString();
        String code = staff.get("employeeCode").asString();
        sessionOf(s, staff, "Hua-own-pass-1", "10.15.5.1");

        // 本主体另一位员工用着的号不行；会员用着的号与商家端无关（商家与会员分开）
        String taken = s.prefix() + "6";
        addContactStaff(s, taken, s.store(), "CLERK");
        assertThat(contact(s, no, taken, null).path("code").asInt()).isEqualTo(70105);

        String free = s.prefix() + "8";
        JsonNode sent = contact(s, no, free, null);
        assertThat(sent.path("code").asInt()).as(sent.toString()).isZero();
        assertThat(sent.get("data").get("sent").asBoolean()).isTrue();
        assertThat(contact(s, no, free, "000000").path("code").asInt()).as("验证码不对").isNotZero();
        String otp = otpStore.peek(free).orElseThrow();
        JsonNode done = contact(s, no, free, otp);
        assertThat(done.path("code").asInt()).as(done.toString()).isZero();
        assertThat(done.get("data").get("staff").get("accountKind").asString()).isEqualTo("CONTACT");
        assertThat(done.get("data").get("staff").get("loginPhone").asString()).isEqualTo(free);

        // 密码不变：门店代码照样进；转成联络型后老板仍可重发（表结构方案 §13-②）
        assertThat(storeLogin(s, code, "Hua-own-pass-1", "10.15.5.2").path("code").asInt()).isZero();
        assertThat(reissue(s.owner(), s.store(), no, "H-1").path("code").asInt()).isZero();

        // 员工登录人不是会员帐号：会员表里没有它
        String person = jdbc.queryForObject("SELECT login_no FROM mch_account WHERE mch_account_no=?", String.class, no);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM usr_account WHERE user_no=?", Integer.class, person)).isZero();
    }

    // ---------------------------------------------------------------- 工具

    /** 门店代码登录 → 改密 → 进入，返回会话令牌 */
    private String sessionOf(Shop s, JsonNode staff, String newPassword, String ip) throws Exception {
        return sessionOf(s, staff, newPassword, ip, staff.get("tempPassword").asString());
    }

    // ---------------------------------------------------------------- W5（TDD-商家端独立登录与员工帐号）

    private static final String DEFAULT_PWD = "Test-Staff-Default-7";

    private JsonNode addStaff(Shop s, Map<String, Object> body) throws Exception {
        return send(post("/biz/staff").header("Authorization", "Bearer " + s.owner()).header("X-Store-No", s.store()),
                json.writeValueAsString(body), "10.15.6.1");
    }

    private JsonNode resetPassword(String token, String store, String accountNo, String password) throws Exception {
        var body = new HashMap<String, Object>(Map.of("mchAccountNo", accountNo));
        if (password != null) body.put("password", password);
        return send(post("/biz/staff/password").header("Authorization", "Bearer " + token).header("X-Store-No", store)
                .header("Idempotency-Key", "PW-" + System.nanoTime()), json.writeValueAsString(body), "10.15.6.2");
    }

    @Test
    @DisplayName("W5-A1 加员工：不传密码用预设密码、首登须改密、不回密码；传了密码直接可用；没配预设密码 DEFAULT_PASSWORD_NOT_CONFIGURED")
    void addWithDefaultOrGivenPassword() throws Exception {
        Shop s = shop("1870045011");
        JsonNode byDefault = addStaff(s, Map.of("displayName", "預設", "storeNo", s.store(), "role", "CLERK"));
        assertThat(byDefault.path("code").asInt()).as(byDefault.toString()).isZero();
        JsonNode staff = byDefault.get("data");
        assertThat(staff.has("tempPassword")).isFalse();
        assertThat(staff.get("pwdChangeRequired").asBoolean()).isTrue();
        JsonNode first = storeLogin(s, staff.get("employeeCode").asString(), DEFAULT_PWD, "10.15.6.3");
        assertThat(first.path("code").asInt()).as(first.toString()).isZero();
        assertThat(first.get("data").get("mustChangePassword").asBoolean()).isTrue();

        JsonNode given = addStaff(s, Map.of("displayName", "自訂", "storeNo", s.store(), "role", "CLERK",
                "password", "Given-pass-11"));
        assertThat(given.path("code").asInt()).as(given.toString()).isZero();
        assertThat(given.get("data").get("pwdChangeRequired").asBoolean()).isFalse();
        JsonNode in = storeLogin(s, given.get("data").get("employeeCode").asString(), "Given-pass-11", "10.15.6.3");
        assertThat(in.path("code").asInt()).as(in.toString()).isZero();
        assertThat(in.get("data").get("mustChangePassword").asBoolean()).isFalse();

        JsonNode blank = addStaff(s, Map.of("displayName", "留空", "storeNo", s.store(), "role", "CLERK", "password", ""));
        assertThat(blank.path("code").asInt()).as(blank.toString()).isZero();
        assertThat(blank.get("data").get("pwdChangeRequired").asBoolean()).isTrue();
        assertThat(storeLogin(s, blank.get("data").get("employeeCode").asString(), DEFAULT_PWD, "10.15.6.3")
                .path("code").asInt()).isZero();

        assertThat(addStaff(s, Map.of("displayName", "短", "storeNo", s.store(), "role", "CLERK", "password", "12345"))
                .path("code").asInt()).isEqualTo(10400);

        Object saved = org.springframework.test.util.ReflectionTestUtils.getField(defaults, "value");
        org.springframework.test.util.ReflectionTestUtils.setField(defaults, "value", null);
        try {
            JsonNode refused = addStaff(s, Map.of("displayName", "沒配", "storeNo", s.store(), "role", "CLERK"));
            assertThat(refused.path("code").asInt()).isEqualTo(10400);
            assertThat(refused.path("data").path("reason").asString()).isEqualTo("DEFAULT_PASSWORD_NOT_CONFIGURED");
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(defaults, "value", saved);
        }
    }

    @Test
    @DisplayName("application.yml 的员工预设密码默认 666666")
    void shippedDefaultPassword() throws Exception {
        var yml = new org.springframework.boot.env.YamlPropertySourceLoader()
                .load("app", new org.springframework.core.io.FileSystemResource("src/main/resources/application.yml")).getFirst();
        assertThat(yml.getProperty("shop.staff.default-password"))
                .hasToString("${SHOP_STAFF_DEFAULT_PASSWORD:666666}");
    }

    @Test
    @DisplayName("W5-A2 重设密码：店长可重设本店店员（踢会话、审计 STAFF_PWD_RESET、不含密码）；另一位店长、老板 70006")
    void managerResetsPassword() throws Exception {
        Shop s = shop("1870045012");
        JsonNode manager = addStoreOnly(s, "店長", s.store(), "MANAGER");
        JsonNode otherManager = addStoreOnly(s, "店長乙", s.store(), "MANAGER");
        JsonNode clerk = addStoreOnly(s, "收銀", s.store(), "CLERK");
        String clerkNo = clerk.get("mchAccountNo").asString();
        String mgr = sessionOf(s, manager, "Mgr-own-pass-2", "10.15.7.1");
        String clerkSession = sessionOf(s, clerk, "Clerk-own-pass-2", "10.15.7.2");

        JsonNode ok = resetPassword(mgr, s.store(), clerkNo, "Reset-pass-22");
        assertThat(ok.path("code").asInt()).as(ok.toString()).isZero();
        assertThat(ok.get("data").get("pwdChangeRequired").asBoolean()).isFalse();
        assertThat(callStatus(get("/biz/context"), clerkSession, s.store())).as("旧会话被登出").isNotEqualTo(0);
        assertThat(storeLogin(s, clerk.get("employeeCode").asString(), "Reset-pass-22", "10.15.7.3").path("code").asInt())
                .isZero();
        assertThat(jdbc.queryForList("SELECT detail FROM sys_audit_log WHERE target LIKE ?", String.class,
                "%" + s.entity() + "%").toString()).doesNotContain("Reset-pass-22");

        JsonNode toDefault = resetPassword(s.owner(), s.store(), clerkNo, null);
        assertThat(toDefault.path("code").asInt()).as(toDefault.toString()).isZero();
        assertThat(toDefault.get("data").get("pwdChangeRequired").asBoolean()).isTrue();

        for (String target : new String[] {otherManager.get("mchAccountNo").asString(), s.ownerNo()}) {
            JsonNode refused = resetPassword(mgr, s.store(), target, "Reset-pass-23");
            assertThat(refused.path("code").asInt()).as(refused.toString()).isEqualTo(70006);
        }
        assertThat(resetPassword(s.owner(), s.store(), s.ownerNo(), "Reset-pass-23").path("code").asInt())
                .as("老板也不能重设自己（全局登录人）").isEqualTo(70006);
    }

    @Test
    @DisplayName("W5-A3 店长可改本店店员的员工编号（权限码 biz:staff:pwd-reset）；改另一位店长 70006")
    void managerUpdatesLogin() throws Exception {
        Shop s = shop("1870045013");
        JsonNode manager = addStoreOnly(s, "店長", s.store(), "MANAGER");
        JsonNode otherManager = addStoreOnly(s, "店長乙", s.store(), "MANAGER");
        JsonNode clerk = addStoreOnly(s, "收銀", s.store(), "CLERK");
        String mgr = sessionOf(s, manager, "Mgr-own-pass-3", "10.15.8.1");
        JsonNode ok = send(post("/biz/staff/login").header("Authorization", "Bearer " + mgr).header("X-Store-No", s.store())
                        .header("Idempotency-Key", "LG-" + System.nanoTime()),
                "{\"mchAccountNo\":\"" + clerk.get("mchAccountNo").asString() + "\",\"employeeCode\":\"2088\"}", "10.15.8.2");
        assertThat(ok.path("code").asInt()).as(ok.toString()).isZero();
        JsonNode refused = send(post("/biz/staff/login").header("Authorization", "Bearer " + mgr).header("X-Store-No", s.store())
                        .header("Idempotency-Key", "LG-" + System.nanoTime()),
                "{\"mchAccountNo\":\"" + otherManager.get("mchAccountNo").asString() + "\",\"employeeCode\":\"2089\"}", "10.15.8.2");
        assertThat(refused.path("code").asInt()).as(refused.toString()).isEqualTo(70006);
    }

    @Test
    @DisplayName("W5-A4/A6 员工自改密码：不能用预设密码；改后本会话保留、其他会话登出、不再要求改密；帐号回员工编号")
    void staffChangesOwnPassword() throws Exception {
        Shop s = shop("1870045014");
        JsonNode clerk = addStaff(s, Map.of("displayName", "自改", "storeNo", s.store(), "role", "CLERK")).get("data");
        String code = clerk.get("employeeCode").asString();
        String one = sessionOf(s, clerk, "Self-pass-41", "10.15.9.1", DEFAULT_PWD);
        String two = enter(storeLogin(s, code, "Self-pass-41", "10.15.9.2").get("data"), null).get("data").get("token").asString();

        JsonNode account = call(get("/biz/auth/account"), one, s.store());
        assertThat(account.path("data").path("employeeCode").asString()).isEqualTo(code);

        JsonNode same = send(post("/biz/staff/me/password").header("Authorization", "Bearer " + one).header("X-Store-No", s.store()),
                "{\"password\":\"" + DEFAULT_PWD + "\"}", "10.15.9.3");
        assertThat(same.path("code").asInt()).isEqualTo(10400);
        assertThat(same.path("data").path("reason").asString()).isEqualTo("SAME_AS_DEFAULT_PASSWORD");

        JsonNode ok = send(post("/biz/staff/me/password").header("Authorization", "Bearer " + one).header("X-Store-No", s.store()),
                "{\"password\":\"Self-pass-42\"}", "10.15.9.3");
        assertThat(ok.path("code").asInt()).as(ok.toString()).isZero();
        assertThat(callStatus(get("/biz/context"), one, s.store())).as("本会话保留").isZero();
        assertThat(callStatus(get("/biz/context"), two, s.store())).as("其他会话登出").isNotEqualTo(0);
        JsonNode again = storeLogin(s, code, "Self-pass-42", "10.15.9.4");
        assertThat(again.path("code").asInt()).as(again.toString()).isZero();
        assertThat(again.get("data").get("mustChangePassword").asBoolean()).isFalse();

        assertThat(send(post("/biz/staff/me/password").header("Authorization", "Bearer " + s.owner()),
                "{\"password\":\"Owner-pass-99\"}", "10.15.9.5").path("code").asInt()).as("老板不走这里").isNotZero();
    }

    @Test
    @DisplayName("W5-A5 员工自己补手机：先发码到新号码，核对后写入（已验证）、其他会话登出；别人用着 70105")
    void staffSetsOwnContact() throws Exception {
        Shop s = shop("1870045015");
        JsonNode clerk = addStoreOnly(s, "補號", s.store(), "CLERK");
        String one = sessionOf(s, clerk, "Contact-pass-51", "10.15.10.1");
        String phone = s.prefix() + "7";
        var req = post("/biz/staff/me/contact").header("Authorization", "Bearer " + one).header("X-Store-No", s.store());
        JsonNode sent = send(req, "{\"loginPhone\":\"" + phone + "\"}", "10.15.10.2");
        assertThat(sent.path("code").asInt()).as(sent.toString()).isZero();
        assertThat(sent.get("data").get("sent").asBoolean()).isTrue();
        String otp = otpStore.peek(phone).orElseThrow();
        JsonNode done = send(post("/biz/staff/me/contact").header("Authorization", "Bearer " + one).header("X-Store-No", s.store()),
                "{\"loginPhone\":\"" + phone + "\",\"otp\":\"" + otp + "\"}", "10.15.10.2");
        assertThat(done.path("code").asInt()).as(done.toString()).isZero();
        assertThat(done.get("data").get("staff").get("accountKind").asString()).isEqualTo("CONTACT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mch_login_credential c JOIN mch_account a ON a.login_no=c.login_no"
                + " WHERE a.mch_account_no=? AND c.cred_type='PHONE' AND c.verified_at IS NOT NULL", Integer.class,
                clerk.get("mchAccountNo").asString())).isEqualTo(1);

        JsonNode other = addStoreOnly(s, "撞號", s.store(), "CLERK");
        String two = sessionOf(s, other, "Contact-pass-52", "10.15.10.3");
        JsonNode taken = send(post("/biz/staff/me/contact").header("Authorization", "Bearer " + two).header("X-Store-No", s.store()),
                "{\"loginPhone\":\"" + phone + "\"}", "10.15.10.4");
        assertThat(taken.path("code").asInt()).isEqualTo(70105);
    }

    private String sessionOf(Shop s, JsonNode staff, String newPassword, String ip, String temp) throws Exception {
        JsonNode r = storeLogin(s, staff.get("employeeCode").asString(), temp, ip);
        assertThat(r.path("code").asInt()).as(r.toString()).isZero();
        JsonNode entered = enter(r.get("data"), newPassword);
        assertThat(entered.path("code").asInt()).as(entered.toString()).isZero();
        return entered.get("data").get("token").asString();
    }

    private JsonNode storeLogin(Shop s, String employeeCode, String password, String ip) throws Exception {
        var req = post("/biz/auth/identities").header("X-Device-Id", s.device()).header("X-Device-Token", s.deviceToken());
        return send(req, json.writeValueAsString(Map.of("grantType", "STORE_EMPLOYEE_PASSWORD",
                "storeCode", s.loginCode(), "principal", employeeCode, "credential", password)), ip);
    }

    private JsonNode enter(JsonNode choice, String newPassword) throws Exception {
        var body = new HashMap<String, Object>(Map.of("ticket", choice.get("ticket").asString(),
                "identityNo", choice.get("identities").get(0).get("identityNo").asString()));
        if (newPassword != null) body.put("newPassword", newPassword);
        return send(post("/biz/auth/identities/enter"), json.writeValueAsString(body), "10.15.0.9");
    }

    private JsonNode reissue(String token, String store, String accountNo, String key) throws Exception {
        var req = post("/biz/staff/temp-password").header("Authorization", "Bearer " + token)
                .header("X-Store-No", store).header("Idempotency-Key", key);
        return send(req, "{\"mchAccountNo\":\"" + accountNo + "\"}", "10.15.0.2");
    }

    private JsonNode contact(Shop s, String accountNo, String phone, String otp) throws Exception {
        var body = new HashMap<String, Object>(Map.of("mchAccountNo", accountNo, "loginPhone", phone));
        if (otp != null) body.put("otp", otp);
        return send(post("/biz/staff/contact").header("Authorization", "Bearer " + s.owner()).header("X-Store-No", s.store()),
                json.writeValueAsString(body), "10.15.0.3");
    }

    private String addContactStaff(Shop s, String phone, String store, String role) throws Exception {
        String no = data(mvc().perform(post("/biz/staff").header("Authorization", "Bearer " + s.owner())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"loginPhone\":\"" + phone + "\"}"))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString())
                .get("mchAccountNo").asString();
        mvc().perform(post("/biz/staff/store").header("Authorization", "Bearer " + s.owner()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mchAccountNo\":\"" + no + "\",\"storeNo\":\"" + store + "\",\"role\":\"" + role + "\",\"granted\":true}"))
                .andExpect(jsonPath("$.code").value(0));
        return no;
    }

    private JsonNode call(MockHttpServletRequestBuilder req, String token, String store) throws Exception {
        return json.readTree(mvc().perform(req.header("Authorization", "Bearer " + token).header("X-Store-No", store))
                .andReturn().getResponse().getContentAsString());
    }

    /** 业务码；没有响应体（401 之类）时返回 HTTP 状态 */
    private int callStatus(MockHttpServletRequestBuilder req, String token, String store) throws Exception {
        var response = mvc().perform(req.header("Authorization", "Bearer " + token).header("X-Store-No", store))
                .andReturn().getResponse();
        String text = response.getContentAsString();
        return text.isBlank() ? response.getStatus() : json.readTree(text).path("code").asInt();
    }

    private JsonNode send(MockHttpServletRequestBuilder req, String body, String ip) throws Exception {
        var response = mvc().perform(req.contentType(MediaType.APPLICATION_JSON).content(body)
                .with(r -> {
                    r.setRemoteAddr(ip);
                    return r;
                })).andReturn().getResponse();
        String text = response.getContentAsString();
        return text.isBlank() ? json.readTree("{\"httpStatus\":" + response.getStatus() + "}") : json.readTree(text);
    }

    private JsonNode contextAt(String token, String storeNo) throws Exception {
        return data(mvc().perform(get("/biz/context").header("Authorization", "Bearer " + token).header("X-Store-No", storeNo))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString());
    }

    private JsonNode data(String body) {
        return json.readTree(body).get("data");
    }

    private String merchant(String phone, String name) throws Exception {
        String user = TestLogin.merchantOwner(mvc(), json, otpStore, phone);
        String body = MerchantApplications.submit(mvc(), json, user, "{\"name\":\"" + name + "\",\"subject\":\"INDIVIDUAL_BIZ\","
                                + "\"contactName\":\"张三\",\"contactPhone\":\"13900000000\","
                                + "\"category\":\"食品\",\"serviceScope\":\"COMMUNITY\","
                                + "\"communityNos\":[\"CM001\"]}");
        String applyNo = json.readTree(body).get("data").get("applyNo").asString();
        mvc().perform(post("/ops/merchant/apply/" + applyNo + "/audit")
                .header("Authorization", "Bearer " + TestLogin.admin(mvc(), json))
                .contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"));
        return TestLogin.merchantOwner(mvc(), json, otpStore, phone);
    }
}
