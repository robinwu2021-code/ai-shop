package ai.neargo.shop.portal.biz;

import ai.neargo.shop.support.MerchantApplications;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.merchant.job.EmployeeCodeBackfillJob;
import ai.neargo.shop.merchant.job.StoreLoginCodeBackfillJob;
import ai.neargo.shop.merchant.service.StoreLoginCodes;
import ai.neargo.shop.merchant.service.impl.EmployeeCodes;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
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
 * 19 号方案「员工门店代码登录」I1–I8、U6、U8、U9：走真实端点、安全链、帐号、角色、设备绑定与限流。
 *
 * <p>限流计数在进程内存里、跨用例共享：每个用例用自己的手机号段、设备号与来源 IP，互不吃对方的额度。
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("员工门店代码登录")
class StoreEmployeeLoginFlowTest {

    private static final String OWNER_PWD = "Owner-pass-19";
    private static final String CLERK_PWD = "Clerk-pass-19";
    private static final AtomicInteger SEQ = new AtomicInteger();

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private OtpStore otpStore;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ai.neargo.shop.merchant.service.MerchantRoleService roles;
    @Autowired private MerchantLoginService logins;
    @Autowired private StoreLoginCodes loginCodes;
    @Autowired private ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper storeMapper;
    @Autowired private ai.neargo.shop.merchant.service.DeviceBindingService devices;
    @Autowired private EmployeeCodes employeeCodes;
    @Autowired private StoreLoginCodeBackfillJob storeBackfill;
    @Autowired private EmployeeCodeBackfillJob employeeBackfill;
    @Autowired private ai.neargo.shop.merchant.service.impl.StaffAuditLogger staffAudit;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    /**
     * 一个主体：老板（设了密码）、店员 CLERK 与店长 MANAGER 都在第一家店；第二家店只有老板能进。
     * 店员登录过一次（有了 usr 帐号）并设了密码；店长没设密码。设备 {@code device} 已由老板绑在第一家店。
     */
    private record Shop(String ownerPhone, String owner, String entity, String store, String loginCode,
                        String ownerNo, String clerkPhone, String clerk, String clerkNo, String clerkUser,
                        String managerNo, String second, String secondCode, String device, String deviceToken,
                        String ownerUser) {}

    private Shop shop(String prefix) throws Exception {
        String ownerPhone = prefix + "1";
        String clerkPhone = prefix + "2";
        String managerPhone = prefix + "3";
        String owner = merchant(ownerPhone, "代码店" + prefix.substring(7));
        String store = data(mvc().perform(get("/biz/store/list").header("Authorization", "Bearer " + owner))
                .andReturn().getResponse().getContentAsString()).get(0).get("storeNo").asString();
        JsonNode ctx = contextAt(owner, store);
        String entity = ctx.get("merchantNo").asString();
        logins.setPassword(ctx.get("userNo").asString(), OWNER_PWD, null, false, null);
        String clerkNo = addStaff(owner, clerkPhone, store, "CLERK");
        String managerNo = addStaff(owner, managerPhone, store, "MANAGER");
        // 员工第一次设密码走「验证码设密码」：写他自己的商家登录人（TDD-商家端独立登录与员工帐号）
        JsonNode reset = setPasswordByOtp(clerkPhone, CLERK_PWD);
        assertThat(reset.path("code").asInt()).as(reset.toString()).isZero();
        String clerkUser = jdbc.queryForObject("SELECT login_no FROM mch_account WHERE mch_account_no=?",
                String.class, clerkNo);
        String clerk = TestLogin.merchantStaff(mvc(), json, otpStore, clerkPhone);
        String second = "SL" + System.nanoTime() % 1_000_000_000L;
        jdbc.update("INSERT INTO mch_store(tenant_no, store_no, entity_no, name, status, is_default)"
                + " VALUES('MAIN', ?, ?, '第二家店', 'ACTIVE', 0)", second, entity);
        String secondCode = loginCodes.ensure(second).orElseThrow();
        String device = "DEV-" + prefix;
        String ownerUser = ctx.get("userNo").asString();
        String token = bind(ownerUser, entity, device, "K-" + prefix, store, true);
        assertThat(token).isNotBlank();
        return new Shop(ownerPhone, owner, entity, store, ctx.get("loginCode").asString(), ctx.get("staffNo").asString(),
                clerkPhone, clerk, clerkNo, clerkUser, managerNo, second, secondCode, device, token, ownerUser);
    }

    // ---------------------------------------------------------------- U8 员工编号

    @Test
    @DisplayName("U8 老板 1001、员工从 1002 依次分配；1001 与已用编号被拒；老板编号不能改；改号回提示")
    void employeeCodes() throws Exception {
        Shop s = shop("1870033001");
        assertThat(contextAt(s.owner(), s.store()).get("employeeCode").asString()).isEqualTo("1001");
        assertThat(s.loginCode()).matches("[0-9]{8}");
        assertThat(codeOf(s.clerkNo())).isEqualTo("1002");
        assertThat(codeOf(s.managerNo())).isEqualTo("1003");
        assertThat(data(call(post("/biz/staff/next-employee-code"), s.owner(), s.store())).get("employeeCode").asString())
                .isEqualTo("1004");

        JsonNode reserved = changeCode(s, s.clerkNo(), "1001");
        assertThat(reserved.path("code").asInt()).as(reserved.toString()).isEqualTo(10400);
        assertThat(reserved.path("data").path("reason").asString()).isEqualTo("EMPLOYEE_CODE_RESERVED");
        JsonNode taken = changeCode(s, s.clerkNo(), "1003");
        assertThat(taken.path("code").asInt()).isEqualTo(10409);
        assertThat(taken.path("data").path("reason").asString()).isEqualTo("EMPLOYEE_CODE_TAKEN");
        assertThat(changeCode(s, s.ownerNo(), "2001").path("code").asInt()).isEqualTo(70006);

        JsonNode ok = changeCode(s, s.clerkNo(), "1010");
        assertThat(ok.path("code").asInt()).as(ok.toString()).isZero();
        assertThat(ok.get("data").get("employeeCode").asString()).isEqualTo("1010");
        assertThat(ok.get("data").get("notice").asString()).isEqualTo("員工需改用新編號登入");
    }

    // ---------------------------------------------------------------- I1 I2 I4 I8 登录

    @Test
    @DisplayName("I1 店员门店代码登录：票据只有这一个身份、预选这家店，进入后直接落在这家店；I8 旧员工号登录仍可用")
    void clerkLogsInWithStoreCode() throws Exception {
        Shop s = shop("1870033002");
        JsonNode r = storeLogin(s.loginCode(), "1002", CLERK_PWD, s.device(), s.deviceToken(), "10.19.2.1");
        assertThat(r.path("code").asInt()).as(r.toString()).isZero();
        JsonNode choice = r.get("data");
        assertThat(choice.get("preselectedStoreNo").asString()).isEqualTo(s.store());
        assertThat(choice.get("identities")).hasSize(1);
        assertThat(choice.get("identities").get(0).get("identityNo").asString()).isEqualTo("STAFF-" + s.clerkNo());

        JsonNode entered = enter(choice);
        assertThat(entered.path("code").asInt()).as(entered.toString()).isZero();
        assertThat(entered.get("data").get("merchant").get("currentStoreNo").asString()).isEqualTo(s.store());
        String token = entered.get("data").get("token").asString();
        assertThat(contextAt(token, s.store()).get("staffNo").asString()).isEqualTo(s.clerkNo());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mch_login_log WHERE device_id=? AND success=1"
                + " AND login_method='STORE_EMPLOYEE' AND store_no=? AND mch_account_no=?", Integer.class,
                s.device(), s.store(), s.clerkNo())).isEqualTo(1);

        JsonNode legacy = send(post("/biz/auth/identities"), null, json.writeValueAsString(Map.of(
                "grantType", "EMPLOYEE_PASSWORD", "companyCode", s.entity(), "principal", "1002",
                "credential", CLERK_PWD)), "10.19.2.1");
        assertThat(legacy.path("code").asInt()).as(legacy.toString()).isZero();
    }

    @Test
    @DisplayName("I2 老板 1001 在主体内任一门店都能登录并收到通知；别的主体的门店代码失败")
    void ownerLogsInToAnyStoreOfTheEntity() throws Exception {
        Shop s = shop("1870033003");
        String dev2 = s.device() + "-B";
        String tok2 = bind(s.ownerUser(), s.entity(), dev2, "K2-" + s.device(), s.second(), true);
        JsonNode r = storeLogin(s.secondCode(), "1001", OWNER_PWD, dev2, tok2, "10.19.3.1");
        assertThat(r.path("code").asInt()).as(r.toString()).isZero();
        assertThat(r.get("data").get("identities").get(0).get("identityNo").asString()).isEqualTo("OWNER");
        JsonNode entered = enter(r.get("data"));
        assertThat(entered.get("data").get("merchant").get("currentStoreNo").asString()).isEqualTo(s.second());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notify_message WHERE dedup_key LIKE ?", Integer.class,
                "STORE_LOGIN_OWNER:" + s.second() + ":%")).isEqualTo(1);

        Shop other = shop("1870033004");
        logins.setPassword(other.ownerUser(), "Other-owner-19", null, false, null);
        JsonNode foreign = storeLogin(other.loginCode(), "1001", OWNER_PWD, other.device(), other.deviceToken(), "10.19.3.2");
        assertThat(foreign.path("code").asInt()).as("另一主体的 1001 是另一个人，密码对不上").isEqualTo(10456);
        assertThat(lastReason(other.device())).isEqualTo("PASSWORD_WRONG");
    }

    @Test
    @DisplayName("I4 员工只用门店代码登录（AC5：手机＋密码不认员工）；验证码重设后只认新密码")
    void samePasswordBothWays() throws Exception {
        Shop s = shop("1870033005");
        assertThat(phonePassword(s.clerkPhone(), CLERK_PWD, "10.19.5.1").path("code").asInt())
                .as("员工的号码只在本主体，手机＋密码只查全局登录人").isEqualTo(10456);
        assertThat(storeLogin(s.loginCode(), "1002", CLERK_PWD, s.device(), s.deviceToken(), "10.19.5.1")
                .path("code").asInt()).isZero();
        assertThat(setPasswordByOtp(s.clerkPhone(), "Clerk-new-19").path("code").asInt()).isZero();
        assertThat(storeLogin(s.loginCode(), "1002", CLERK_PWD, s.device(), s.deviceToken(), "10.19.5.1")
                .path("code").asInt()).isEqualTo(10456);
        assertThat(storeLogin(s.loginCode(), "1002", "Clerk-new-19", s.device(), s.deviceToken(), "10.19.5.1")
                .path("code").asInt()).isZero();
    }

    // ---------------------------------------------------------------- I3 I6 失败

    @Test
    @DisplayName("I3 编号不存在、密码错、不属于这家店、没设密码：一律 10456，审计原因各不相同")
    void failuresLookTheSame() throws Exception {
        Shop s = shop("1870033006");
        String dev2 = s.device() + "-B";
        String tok2 = bind(s.ownerUser(), s.entity(), dev2, "K2-" + s.device(), s.second(), true);
        String ip = "10.19.6.1";

        assertThat(storeLogin(s.loginCode(), "9999", CLERK_PWD, s.device(), s.deviceToken(), ip).path("code").asInt()).isEqualTo(10456);
        assertThat(lastReason(s.device())).isEqualTo("EMPLOYEE_NOT_FOUND");
        assertThat(storeLogin(s.loginCode(), "1002", "Wrong-pass-19", s.device(), s.deviceToken(), ip).path("code").asInt()).isEqualTo(10456);
        assertThat(lastReason(s.device())).isEqualTo("PASSWORD_WRONG");
        assertThat(storeLogin(s.secondCode(), "1002", CLERK_PWD, dev2, tok2, ip).path("code").asInt()).isEqualTo(10456);
        assertThat(lastReason(dev2)).isEqualTo("NOT_IN_STORE");
        // 新加的员工都有预设密码（AC6）；没有密码的只剩迁移前的老员工，这里直接删掉凭证模拟
        jdbc.update("DELETE FROM mch_login_credential WHERE cred_type='PASSWORD' AND login_no="
                + "(SELECT login_no FROM mch_account WHERE mch_account_no=?)", s.managerNo());
        assertThat(storeLogin(s.loginCode(), "1003", "Any-pass-19", s.device(), s.deviceToken(), ip).path("code").asInt()).isEqualTo(10456);
        assertThat(lastReason(s.device())).as("没有密码的老员工").isEqualTo("PASSWORD_NOT_SET");
        assertThat(storeLogin("99999999", "1002", CLERK_PWD, s.device(), s.deviceToken(), ip).path("code").asInt()).isEqualTo(10456);
        assertThat(lastReason(s.device())).isEqualTo("STORE_NOT_FOUND");

        jdbc.update("UPDATE mch_store SET status='CLOSED' WHERE store_no=?", s.store());
        JsonNode closed = storeLogin(s.loginCode(), "1002", CLERK_PWD, s.device(), s.deviceToken(), ip);
        assertThat(closed.path("code").asInt()).as(closed.toString()).isEqualTo(70006);
        assertThat(closed.path("data").path("reason").asString()).isEqualTo("STORE_CLOSED");
    }

    @Test
    @DisplayName("I6 设备没绑、绑到别家店、密钥错、改绑后的旧密钥：都是 DEVICE_NOT_BOUND；没 pos:device 的人绑定不发密钥")
    void deviceMustBeBoundToTheStore() throws Exception {
        Shop s = shop("1870033007");
        String ip = "10.19.7.1";
        assertDeviceRejected(storeLogin(s.loginCode(), "1002", CLERK_PWD, "DEV-UNKNOWN-7", "x", ip));
        assertDeviceRejected(storeLogin(s.loginCode(), "1002", CLERK_PWD, s.device(), "wrong-token", ip));
        assertDeviceRejected(storeLogin(s.loginCode(), "1002", CLERK_PWD, s.device(), null, ip));
        assertDeviceRejected(storeLogin(s.secondCode(), "1001", OWNER_PWD, s.device(), s.deviceToken(), ip));

        String fresh = bind(s.ownerUser(), s.entity(), s.device(), "K-again-7", s.store(), true);
        assertThat(fresh).isNotEqualTo(s.deviceToken());
        assertDeviceRejected(storeLogin(s.loginCode(), "1002", CLERK_PWD, s.device(), s.deviceToken(), ip));
        assertThat(storeLogin(s.loginCode(), "1002", CLERK_PWD, s.device(), fresh, ip).path("code").asInt()).isZero();

        // 没有 pos:device 的人（控制器按 target.can(pos:device) 传 false）对同一家店重绑：不回密钥，原来的照用
        var issued = secret(s.device());
        assertThat(bind(s.clerkUser(), s.entity(), s.device(), "K-clerk-7", s.store(), false)).isNull();
        assertThat(secret(s.device())).as("哈希、签发时间、签发人都不动").isEqualTo(issued);
        assertThat(storeLogin(s.loginCode(), "1002", CLERK_PWD, s.device(), fresh, ip).path("code").asInt()).isZero();

        // 换到别的店：旧密钥作废，换回来也不恢复
        assertThat(bind(s.ownerUser(), s.entity(), s.device(), "K-clerk-8", s.second(), false)).isNull();
        assertThat(secret(s.device()).values()).containsOnlyNulls();
        assertThat(bind(s.ownerUser(), s.entity(), s.device(), "K-clerk-9", s.store(), false)).isNull();
        assertDeviceRejected(storeLogin(s.loginCode(), "1002", CLERK_PWD, s.device(), fresh, ip));

        // 解绑后再绑回同一家店：同样要有权的人重新签发
        String again = bind(s.ownerUser(), s.entity(), s.device(), "K-again-8", s.store(), true);
        assertThat(devices.revoke("MAIN", s.device(), "OPS")).isTrue();
        assertThat(bind(s.ownerUser(), s.entity(), s.device(), "K-clerk-10", s.store(), false)).isNull();
        assertDeviceRejected(storeLogin(s.loginCode(), "1002", CLERK_PWD, s.device(), again, ip));
    }

    private Map<String, Object> secret(String device) {
        return jdbc.queryForMap("SELECT device_secret_hash, secret_issued_at, secret_issued_by"
                + " FROM mch_device_binding WHERE device_id=?", device);
    }

    // ---------------------------------------------------------------- I5 限流

    @Test
    @DisplayName("I5 人：连错 10 次锁住；成功不计数")
    void personLimitIsShared() throws Exception {
        Shop s = shop("1870033008");
        for (int i = 0; i < 12; i++) {
            assertThat(storeLogin(s.loginCode(), "1002", CLERK_PWD, s.device(), s.deviceToken(), "10.19.8.1")
                    .path("code").asInt()).as("成功不计数").isZero();
        }
        for (int i = 0; i < 10; i++) {
            assertThat(storeLogin(s.loginCode(), "1002", "Wrong-" + i, s.device() + "-" + i, null, "10.19.8.2")
                    .path("code").asInt()).isEqualTo(70006);
        }
        assertThat(storeLogin(s.loginCode(), "1002", CLERK_PWD, s.device(), s.deviceToken(), "10.19.8.1")
                .path("code").asInt()).as("设备不符不计人的额度").isZero();
        for (int i = 0; i < 10; i++) {
            assertThat(storeLogin(s.loginCode(), "1002", "Wrong-" + i, s.device(), s.deviceToken(), "10.19.8.3")
                    .path("code").asInt()).isEqualTo(10456);
        }
        assertThat(storeLogin(s.loginCode(), "1002", CLERK_PWD, s.device(), s.deviceToken(), "10.19.8.1")
                .path("code").asInt()).isEqualTo(10429);
        assertThat(lastReason(s.device())).isEqualTo("RATE_LIMITED");
    }

    @Test
    @DisplayName("I5 设备 20 次、IP 30 次、门店 50 次（门店满时通知老板）")
    void deviceIpAndStoreLimits() throws Exception {
        Shop s = shop("1870033009");
        // 设备：20 次失败后这台设备上谁都登不进
        for (int i = 0; i < 20; i++) {
            storeLogin(s.loginCode(), String.valueOf(5000 + i), CLERK_PWD, s.device(), s.deviceToken(), "10.19.9." + (i + 1));
        }
        assertThat(storeLogin(s.loginCode(), "1002", CLERK_PWD, s.device(), s.deviceToken(), "10.19.9.200")
                .path("code").asInt()).isEqualTo(10429);

        // IP：30 次失败（各用一台没绑定的设备）后这个 IP 被挡
        for (int i = 0; i < 30; i++) {
            storeLogin(s.loginCode(), "1002", CLERK_PWD, "DEV-IP-9-" + i, "x", "10.19.99.1");
        }
        String dev2 = s.device() + "-B";
        String tok2 = bind(s.ownerUser(), s.entity(), dev2, "K2-" + s.device(), s.store(), true);
        assertThat(storeLogin(s.loginCode(), "1002", CLERK_PWD, dev2, tok2, "10.19.99.1").path("code").asInt()).isEqualTo(10429);
        assertThat(storeLogin(s.loginCode(), "1002", CLERK_PWD, dev2, tok2, "10.19.99.2").path("code").asInt()).isZero();

        // 门店：已有 20 次（设备那一轮），再 30 次凑满 50；用两台设备、不同 IP、不同编号避开其它键
        String dev3 = s.device() + "-C";
        String tok3 = bind(s.ownerUser(), s.entity(), dev3, "K3-" + s.device(), s.store(), true);
        for (int i = 0; i < 30; i++) {
            boolean b = i < 15;
            storeLogin(s.loginCode(), String.valueOf(6000 + i), CLERK_PWD, b ? dev2 : dev3, b ? tok2 : tok3, "10.19.98." + (i + 1));
        }
        assertThat(storeLogin(s.loginCode(), "1002", CLERK_PWD, dev3, tok3, "10.19.97.1").path("code").asInt()).isEqualTo(10429);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notify_message WHERE dedup_key LIKE ?", Integer.class,
                "STORE_LOGIN_LOCKED:" + s.store() + ":%")).isEqualTo(1);
    }

    // ---------------------------------------------------------------- I7 店长授权

    @Test
    @DisplayName("I7 店长授权可用员工编号 + 密码；编号只在当前主体内找人")
    void managerGrantByEmployeeCode() throws Exception {
        Shop s = shop("1870033010");
        JsonNode ok = grant(s, "1001", OWNER_PWD);
        assertThat(ok.path("code").asInt()).as(ok.toString()).isZero();
        assertThat(ok.get("data").get("approverNo").asString()).isEqualTo(s.ownerNo());

        Shop other = shop("1870033011");
        // 另一主体老板的密码，配本主体的 1001：找到的是本主体老板，密码对不上
        assertThat(grant(s, "1001", OWNER_PWD + "x").path("code").asInt()).isEqualTo(10456);
        assertThat(grant(other, "1001", OWNER_PWD).path("code").asInt()).isZero();
        assertThat(grant(s, "8888", OWNER_PWD).path("code").asInt()).isEqualTo(10456);
    }

    // ---------------------------------------------------------------- 岗位名的语言

    @Test
    @DisplayName("★★★ 台湾店：平台内置岗位在登录身份、当前门店、角色列表里都是繁体，不显示角色码；简体照旧；改过名的、商家自己取的原样")
    void platformRoleNamesFollowTheLanguage() throws Exception {
        Shop s = shop("1870033014");
        jdbc.update("INSERT INTO mch_role_local(tenant_no, entity_no) VALUES('MAIN', ?)", s.entity());
        role("@SYSTEM", "SYS_FNB_CASHIER", "餐饮收银员", true);
        role("@SYSTEM", "SYS_MANAGER", "店长", true);
        role("@SYSTEM", "SYS_CLERK", "前台", true);
        role(s.entity(), "R-NIGHT", "夜班收银员", false);
        try {
            hold(s, "SYS_FNB_CASHIER");
            assertThat(shownRole(s, "zh-Hant")).isEqualTo("餐飲收銀員");
            assertThat(shownRole(s, "zh-CN")).isEqualTo("餐饮收银员");
            assertThat(contextRoleNames(s, "zh-Hant").get("SYS_FNB_CASHIER").asString()).isEqualTo("餐飲收銀員");
            assertThat(contextRoleNames(s, "zh-CN").get("SYS_FNB_CASHIER").asString()).isEqualTo("餐饮收银员");

            hold(s, "SYS_MANAGER");
            assertThat(shownRole(s, "zh-Hant")).as("旧版 Pocket 把「店長」当老板").isEqualTo("主管");
            assertThat(contextRoleNames(s, "zh-Hant").get("SYS_MANAGER").asString()).isEqualTo("店長");

            hold(s, "R-NIGHT");
            assertThat(contextRoleNames(s, "zh-Hant").get("R-NIGHT").asString()).isEqualTo("夜班收银员");

            // 直接问服务：/biz/roles 还要读岗位模板表，测试库没有
            org.springframework.context.i18n.LocaleContextHolder.setLocale(java.util.Locale.TRADITIONAL_CHINESE);
            assertThat(roles.list(s.entity())).extracting(ai.neargo.shop.merchant.dto.RoleVO::name)
                    .contains("餐飲收銀員", "店長", "前台", "夜班收银员");
            hold(s, "SYS_CLERK");
            assertThat(contextRoleNames(s, "zh-Hant").get("SYS_CLERK").asString()).as("运营改过名的").isEqualTo("前台");
        } finally {
            org.springframework.context.i18n.LocaleContextHolder.resetLocaleContext();
            jdbc.update("DELETE FROM mch_role WHERE entity_no='@SYSTEM'");
        }
    }

    private void role(String owner, String code, String name, boolean builtin) {
        jdbc.update("INSERT INTO mch_role(tenant_no, entity_no, role_code, name, builtin, perms, created_at, updated_at)"
                + " VALUES('MAIN', ?, ?, ?, ?, '[\"biz:order:view\"]', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                owner, code, name, builtin);
    }

    /** 店员在这家店改担任这个角色 */
    private void hold(Shop s, String code) {
        assertThat(jdbc.update("UPDATE mch_grant SET role_code=? WHERE actor_no=? AND resource_no=? AND grant_kind='ROLE'",
                code, "MCH:" + s.clerkNo(), s.store())).isEqualTo(1);
    }

    private String shownRole(Shop s, String language) throws Exception {
        JsonNode r = send(post("/biz/auth/identities").header("X-Device-Id", s.device())
                .header("X-Device-Token", s.deviceToken()).header("Accept-Language", language), null,
                json.writeValueAsString(Map.of("grantType", "STORE_EMPLOYEE_PASSWORD", "storeCode", s.loginCode(),
                        "principal", "1002", "credential", CLERK_PWD)), "10.19.14.1");
        assertThat(r.path("code").asInt()).as(r.toString()).isZero();
        return r.get("data").get("identities").get(0).get("role").asString();
    }

    private JsonNode contextRoleNames(Shop s, String language) throws Exception {
        return data(mvc().perform(get("/biz/context").header("Authorization", "Bearer " + s.clerk())
                .header("X-Store-No", s.store()).header("Accept-Language", language))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString()).get("staffRoleNames");
    }

    // ---------------------------------------------------------------- U6 U9 补偿

    @Test
    @DisplayName("U6 门店代码补偿：没码的门店按建店先后发码，再跑不变")
    void storeBackfill() throws Exception {
        Shop s = shop("1870033012");
        jdbc.update("UPDATE mch_store SET login_code=NULL WHERE store_no IN (?, ?)", s.store(), s.second());
        // 应用写的 created_at 带毫秒、MySQL 存秒时会进位，测试里直接 INSERT 的第二家店可能「早」于第一家：明确拉开一秒
        // TIMESTAMPADD 在 MySQL 与测试用的 H2 上都认；「+ INTERVAL 1 SECOND」H2 解析不了
        jdbc.update("UPDATE mch_store SET created_at=(SELECT t.c FROM (SELECT TIMESTAMPADD(SECOND, 1, created_at) AS c"
                + " FROM mch_store WHERE store_no=?) t) WHERE store_no=?", s.store(), s.second());
        // 顺序看待发清单本身：游标是全库共用的（别的用例、别的门店随时在领号），号的大小说明不了先后
        List<String> pending = storeMapper.storesWithoutLoginCode(10_000);
        assertThat(pending.indexOf(s.store())).as("先建的店排在前面").isGreaterThanOrEqualTo(0)
                .isLessThan(pending.indexOf(s.second()));
        storeBackfill.runOnce();
        String first = loginCodeOf(s.store());
        String second = loginCodeOf(s.second());
        assertThat(first).matches("[0-9]{8}");
        assertThat(second).matches("[0-9]{8}").isNotEqualTo(first);
        storeBackfill.runOnce();
        assertThat(loginCodeOf(s.store())).isEqualTo(first);
        assertThat(loginCodeOf(s.second())).isEqualTo(second);
    }

    @Test
    @DisplayName("U9 员工编号补偿：老板补成 1001，占着 1001 的员工挪到新号，没编号的员工补发；重跑不变")
    void employeeBackfill() throws Exception {
        Shop s = shop("1870033013");
        jdbc.update("UPDATE mch_account SET employee_code=NULL WHERE mch_account_no IN (?, ?)", s.ownerNo(), s.managerNo());
        jdbc.update("UPDATE mch_account SET employee_code='1001' WHERE mch_account_no=?", s.clerkNo());
        assertThat(employeeCodes.entitiesToNormalize(10_000)).contains(s.entity());
        employeeBackfill.runOnce();
        assertThat(codeOf(s.ownerNo())).isEqualTo("1001");
        assertThat(codeOf(s.clerkNo())).isEqualTo("1002");
        assertThat(codeOf(s.managerNo())).isEqualTo("1003");
        assertThat(staffAudit.read(s.entity(), s.clerkNo()))
                .filteredOn(e -> String.valueOf(e.detail()).startsWith("系統調整員工編號")).hasSize(1);
        assertThat(employeeCodes.normalize(s.entity())).isZero();
        assertThat(employeeCodes.entitiesToNormalize(10_000)).doesNotContain(s.entity());
    }

    // ---------------------------------------------------------------- 装配

    private void assertDeviceRejected(JsonNode r) {
        assertThat(r.path("code").asInt()).as(r.toString()).isEqualTo(70006);
        assertThat(r.path("data").path("reason").asString()).isEqualTo("DEVICE_NOT_BOUND");
    }

    private String lastReason(String device) {
        return jdbc.queryForObject("SELECT reason FROM mch_login_log WHERE device_id=? ORDER BY id DESC LIMIT 1",
                String.class, device);
    }

    private String codeOf(String accountNo) {
        return jdbc.queryForObject("SELECT employee_code FROM mch_account WHERE mch_account_no=?", String.class, accountNo);
    }

    private String loginCodeOf(String storeNo) {
        return jdbc.queryForObject("SELECT login_code FROM mch_store WHERE store_no=?", String.class, storeNo);
    }

    private JsonNode storeLogin(String storeCode, String employeeCode, String password, String device, String token,
                                String ip) throws Exception {
        var req = post("/biz/auth/identities");
        if (device != null) req.header("X-Device-Id", device);
        if (token != null) req.header("X-Device-Token", token);
        return send(req, null, json.writeValueAsString(Map.of("grantType", "STORE_EMPLOYEE_PASSWORD",
                "storeCode", storeCode, "principal", employeeCode, "credential", password)), ip);
    }

    private JsonNode setPasswordByOtp(String phone, String password) throws Exception {
        mvc().perform(post("/biz/auth/otp/send").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone\":\"" + phone + "\"}"));
        String code = otpStore.peek(phone).orElseThrow();
        return send(post("/biz/auth/identities"), null, json.writeValueAsString(Map.of("grantType", "PHONE_OTP",
                "principal", phone, "credential", code, "newPassword", password, "agreed", true)), "10.19.0.3");
    }

        private JsonNode phonePassword(String phone, String password, String ip) throws Exception {
        return send(post("/biz/auth/identities"), null, json.writeValueAsString(Map.of("grantType", "PASSWORD",
                "principal", phone, "credential", password)), ip);
    }

    private JsonNode enter(JsonNode choice) throws Exception {
        return send(post("/biz/auth/identities/enter"), null, json.writeValueAsString(Map.of(
                "ticket", choice.get("ticket").asString(),
                "identityNo", choice.get("identities").get(0).get("identityNo").asString())), "10.19.0.1");
    }

    /**
     * 设备绑店。端点 {@code POST /biz/devices/current/store} 只在 commerce 打开时装配（DeviceStoreSwitchTest 覆盖它的响应），
     * 这里直接走它背后的服务，{@code issue} 即控制器按调用人有没有 pos:device 算出来的那个布尔
     */
    private String bind(String ownerUser, String entity, String device, String key, String target, boolean issue) {
        return devices.bind(ai.neargo.shop.auth.LoginUser.merchantByUser(ownerUser, null), device, key, entity, target, issue);
    }

    private JsonNode changeCode(Shop s, String accountNo, String code) throws Exception {
        var req = post("/biz/staff/login").header("Idempotency-Key", "EC-" + SEQ.incrementAndGet())
                .header("Authorization", "Bearer " + s.owner()).header("X-Store-No", s.store());
        return send(req, null, "{\"mchAccountNo\":\"" + accountNo + "\",\"employeeCode\":\"" + code + "\"}", "10.19.0.1");
    }

    private JsonNode grant(Shop s, String principal, String password) throws Exception {
        var body = new HashMap<String, Object>(Map.of("storeNo", s.store(), "perm", BizPerms.PAY_REFUND,
                "requesterNo", s.clerkNo(), "method", "PASSWORD", "principal", principal, "credential", password));
        var req = post("/biz/auth/manager-grants").header("Authorization", "Bearer " + s.clerk()).header("X-Store-No", s.store());
        return send(req, null, json.writeValueAsString(body), "10.19.0.2");
    }

    private JsonNode call(MockHttpServletRequestBuilder req, String token, String store) throws Exception {
        return json.readTree(mvc().perform(req.header("Authorization", "Bearer " + token).header("X-Store-No", store))
                .andReturn().getResponse().getContentAsString());
    }

    private JsonNode send(MockHttpServletRequestBuilder req, String unused, String body, String ip) throws Exception {
        var response = mvc().perform(req.contentType(MediaType.APPLICATION_JSON).content(body)
                .with(r -> {
                    r.setRemoteAddr(ip);
                    return r;
                })).andReturn().getResponse();
        String text = response.getContentAsString();
        // 没有响应体的失败（过滤器挡下、路由不到）也要看得见状态码
        return text.isBlank() ? json.readTree("{\"httpStatus\":" + response.getStatus() + "}") : json.readTree(text);
    }

    private JsonNode contextAt(String token, String storeNo) throws Exception {
        return data(mvc().perform(get("/biz/context").header("Authorization", "Bearer " + token).header("X-Store-No", storeNo))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString());
    }

    private JsonNode data(JsonNode body) {
        return body.get("data");
    }

    private JsonNode data(String body) {
        return json.readTree(body).get("data");
    }

    private String addStaff(String owner, String phone, String store, String role) throws Exception {
        String no = data(mvc().perform(post("/biz/staff").header("Authorization", "Bearer " + owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"loginPhone\":\"" + phone + "\"}"))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString())
                .get("mchAccountNo").asString();
        mvc().perform(post("/biz/staff/store").header("Authorization", "Bearer " + owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mchAccountNo\":\"" + no + "\",\"storeNo\":\"" + store + "\",\"role\":\"" + role + "\",\"granted\":true}"))
                .andExpect(jsonPath("$.code").value(0));
        return no;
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
