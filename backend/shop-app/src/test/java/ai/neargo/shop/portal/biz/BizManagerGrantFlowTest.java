package ai.neargo.shop.portal.biz;

import ai.neargo.shop.support.MerchantApplications;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.merchant.service.PosStaffPinService;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import java.time.Instant;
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

/**
 * TDD-POS统一登录与角色权限 S-4：店长授权单（06 号契约 §6.1、§6.6、§6.9）。走真实端点、安全链、帐号与角色表。
 * PIN 要服务端 pepper：本类自带一把测试用的（32 个零字节），不是任何环境的值。
 */
@SpringBootTest(properties = "shop.pos-pin.pepper=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
@ActiveProfiles("test")
@DisplayName("S-4 店长授权单")
class BizManagerGrantFlowTest {

    private static final String OWNER_PASSWORD = "Owner-pass-01";

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private OtpStore otpStore;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MerchantLoginService logins;
    @Autowired private PosStaffPinService pins;
    @Autowired private ManagerGrantPort grants;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    /** 一家店：老板（设了密码）、店员 CLERK、店长 MANAGER */
    private record Shop(String phone, String owner, String entity, String store, String ownerNo,
                        String clerk, String clerkNo, String managerNo) {}

    private Shop shop(String ownerPhone, String clerkPhone, String managerPhone) throws Exception {
        String owner = merchant(ownerPhone, "授权店" + ownerPhone.substring(7));
        String store = data(mvc().perform(get("/biz/store/list").header("Authorization", "Bearer " + owner))
                .andReturn().getResponse().getContentAsString()).get(0).get("storeNo").asString();
        JsonNode ctx = contextAt(owner, store);
        String entity = ctx.get("merchantNo").asString();
        logins.setPassword(ctx.get("userNo").asString(), OWNER_PASSWORD, null, false, null);
        String clerkNo = addStaff(owner, clerkPhone, store, "CLERK");
        String managerNo = addStaff(owner, managerPhone, store, "MANAGER");
        String clerk = TestLogin.merchantStaff(mvc(), json, otpStore, clerkPhone);
        return new Shop(ownerPhone, owner, entity, store, ctx.get("staffNo").asString(), clerk, clerkNo, managerNo);
    }

    @Test
    @DisplayName("店员凭老板密码拿到退款授权：5 分钟、一次性，核销要门店、权限、申请人都对上")
    void passwordGrantIsSingleUseAndBound() throws Exception {
        Shop s = shop("18700310001", "18700310002", "18700310003");
        JsonNode issued = issue(s.clerk(), s.store(), BizPerms.PAY_REFUND, s.clerkNo(), "PASSWORD", s.phone(), OWNER_PASSWORD);
        assertThat(issued.path("code").asInt()).as(issued.toString()).isZero();
        JsonNode g = issued.get("data");
        assertThat(g.get("approverNo").asString()).isEqualTo(s.ownerNo());
        assertThat(g.get("perm").asString()).isEqualTo(BizPerms.PAY_REFUND);
        assertThat(Instant.parse(g.get("expiresAt").asString())).isBetween(Instant.now().plusSeconds(240), Instant.now().plusSeconds(301));
        String grantNo = g.get("grantNo").asString();

        assertReason(() -> grants.consume(s.entity(), s.store(), grantNo, BizPerms.PAY_COLLECT, s.clerkNo(), "R0"), "MISMATCH");
        assertReason(() -> grants.consume(s.entity(), s.store(), grantNo, BizPerms.PAY_REFUND, s.managerNo(), "R0"), "MISMATCH");
        assertThat(grants.consume(s.entity(), s.store(), grantNo, BizPerms.PAY_REFUND, s.clerkNo(), "R1").approverNo())
                .isEqualTo(s.ownerNo());
        // 同一业务号重试（储值退款同一单重发，22 号 D8）：仍放行；别的业务号、别的申请人照旧拒
        assertThat(grants.consume(s.entity(), s.store(), grantNo, BizPerms.PAY_REFUND, s.clerkNo(), "R1").approverNo())
                .isEqualTo(s.ownerNo());
        assertReason(() -> grants.consume(s.entity(), s.store(), grantNo, BizPerms.PAY_REFUND, s.managerNo(), "R1"), "MISMATCH");
        assertReason(() -> grants.consume(s.entity(), s.store(), grantNo, BizPerms.PAY_REFUND, s.clerkNo(), "R2"), "USED");
        assertReason(() -> grants.consume(s.entity(), s.store(), "MGA-NO-SUCH", BizPerms.PAY_REFUND, s.clerkNo(), "R2"), "NOT_FOUND");

        String second = issue(s.clerk(), s.store(), BizPerms.PAY_REFUND, s.clerkNo(), "PASSWORD", s.phone(), OWNER_PASSWORD)
                .get("data").get("grantNo").asString();
        jdbc.update("UPDATE mch_manager_grant SET expires_at_ms=1 WHERE grant_no=?", second);
        assertReason(() -> grants.consume(s.entity(), s.store(), second, BizPerms.PAY_REFUND, s.clerkNo(), "R3"), "EXPIRED");
    }

    @Test
    @DisplayName("店长就是申请人回 70088；申请人不是自己回 70006；PIN 关着回 70006 PIN_DISABLED")
    void rejectsSamePersonForeignRequesterAndDisabledPin() throws Exception {
        Shop s = shop("18700310011", "18700310012", "18700310013");
        JsonNode same = issue(s.owner(), s.store(), BizPerms.PAY_REFUND, s.ownerNo(), "PASSWORD", s.phone(), OWNER_PASSWORD);
        assertThat(same.path("code").asInt()).as(same.toString()).isEqualTo(70088);
        assertThat(same.path("data").path("reason").asString()).isEqualTo("SAME_PERSON");

        JsonNode foreign = issue(s.clerk(), s.store(), BizPerms.PAY_REFUND, s.managerNo(), "PASSWORD", s.phone(), OWNER_PASSWORD);
        assertThat(foreign.path("code").asInt()).isEqualTo(70006);
        assertThat(foreign.path("data").path("reason").asString()).isEqualTo("REQUESTER_MISMATCH");

        JsonNode pinOff = issue(s.clerk(), s.store(), BizPerms.PAY_REFUND, s.clerkNo(), "PIN", s.managerNo(), "2580");
        assertThat(pinOff.path("code").asInt()).isEqualTo(70006);
        assertThat(pinOff.path("data").path("reason").asString()).isEqualTo("PIN_DISABLED");
    }

    @Test
    @DisplayName("PIN 开着：店长 PIN 授权退款成功；店长没有的权限回 70006 NO_PERM；PIN 错回 10456")
    void pinGrantChecksApproverPermission() throws Exception {
        Shop s = shop("18700310021", "18700310022", "18700310023");
        jdbc.update("UPDATE mch_entity SET pos_pin_enabled=1 WHERE entity_no=?", s.entity());
        var scope = new PosStaffPinService.Scope("MAIN", s.entity(), s.store(), "MCH", s.managerNo());
        assertThat(pins.save(scope, "2580", null).outcome()).isEqualTo(PosStaffPinService.Outcome.SAVED);

        JsonNode ok = issue(s.clerk(), s.store(), BizPerms.PAY_REFUND, s.clerkNo(), "PIN", s.managerNo(), "2580");
        assertThat(ok.path("code").asInt()).as(ok.toString()).isZero();
        assertThat(ok.get("data").get("approverNo").asString()).isEqualTo(s.managerNo());

        JsonNode noPerm = issue(s.clerk(), s.store(), BizPerms.FINANCE, s.clerkNo(), "PIN", s.managerNo(), "2580");
        assertThat(noPerm.path("code").asInt()).as(noPerm.toString()).isEqualTo(70006);
        assertThat(noPerm.path("data").path("reason").asString()).isEqualTo("NO_PERM");

        JsonNode wrong = issue(s.clerk(), s.store(), BizPerms.PAY_REFUND, s.clerkNo(), "PIN", s.managerNo(), "9999");
        assertThat(wrong.path("code").asInt()).isEqualTo(10456);
        assertThat(jdbc.queryForObject("SELECT failed_count FROM mch_pos_staff_pin WHERE actor_no=?", Integer.class,
                s.managerNo())).as("授权失败不动 PIN 表自己的计数").isZero();
    }

    @Test
    @DisplayName("店长凭证连错 5 次锁 15 分钟：第 6 次就算对也回 70104 LOCKED")
    void locksAfterFiveFailures() throws Exception {
        Shop s = shop("18700310031", "18700310032", "18700310033");
        for (int i = 0; i < 5; i++) {
            assertThat(issue(s.clerk(), s.store(), BizPerms.PAY_REFUND, s.clerkNo(), "PASSWORD", s.phone(), "Wrong-pass-0" + i)
                    .path("code").asInt()).isEqualTo(10456);
        }
        JsonNode locked = issue(s.clerk(), s.store(), BizPerms.PAY_REFUND, s.clerkNo(), "PASSWORD", s.phone(), OWNER_PASSWORD);
        assertThat(locked.path("code").asInt()).as(locked.toString()).isEqualTo(70104);
        assertThat(locked.path("data").path("reason").asString()).isEqualTo("LOCKED");
        assertThat(locked.path("data").path("retryAfterSeconds").asInt()).isPositive();
    }

    @Test
    @DisplayName("离线授权补报：按设备授权号防重，重复补报回同一张单；记下店长此刻有没有该权限")
    void offlineReportIsIdempotent() throws Exception {
        Shop s = shop("18700310041", "18700310042", "18700310043");
        setPin(s, s.managerNo());
        String body = offlineBody(s.store(), "LG-1", s.clerkNo(), s.managerNo());
        JsonNode first = send(s.clerk(), s.store(), "/biz/auth/manager-grants/offline", body);
        assertThat(first.path("code").asInt()).as(first.toString()).isZero();
        assertThat(first.get("data").get("approverHadPerm").asBoolean()).isTrue();
        JsonNode again = send(s.clerk(), s.store(), "/biz/auth/manager-grants/offline", body);
        assertThat(again.get("data").get("grantNo").asString()).isEqualTo(first.get("data").get("grantNo").asString());
        String grantNo = first.get("data").get("grantNo").asString();
        assertReason(() -> grants.consume(s.entity(), s.store(), grantNo, BizPerms.PAY_REFUND, s.clerkNo(), "R"), "MISMATCH");
    }

    @Test
    @DisplayName("离线授权补报：申请人只能是登录的本人；店长不能是本人；店长在本店没有可离线核验的 PIN 不认")
    void offlineReportChecksRequesterAndApprover() throws Exception {
        Shop s = shop("18700310051", "18700310052", "18700310053");
        setPin(s, s.managerNo());
        String path = "/biz/auth/manager-grants/offline";

        JsonNode foreign = send(s.clerk(), s.store(), path, offlineBody(s.store(), "LG-F", s.ownerNo(), s.managerNo()));
        assertThat(foreign.path("code").asInt()).as("替别人补报：%s", foreign).isEqualTo(70006);
        assertThat(foreign.path("data").path("reason").asString()).isEqualTo("REQUESTER_MISMATCH");

        JsonNode same = send(s.clerk(), s.store(), path, offlineBody(s.store(), "LG-S", s.clerkNo(), s.clerkNo()));
        assertThat(same.path("code").asInt()).as("自己批自己：%s", same).isEqualTo(70088);
        assertThat(same.path("data").path("reason").asString()).isEqualTo("SAME_PERSON");

        JsonNode noPin = send(s.clerk(), s.store(), path, offlineBody(s.store(), "LG-N", s.clerkNo(), s.ownerNo()));
        assertThat(noPin.path("code").asInt()).as("老板有权限但没设 PIN，离线批不了：%s", noPin).isEqualTo(70006);
        assertThat(noPin.path("data").path("reason").asString()).isEqualTo("APPROVER_NO_OFFLINE_PIN");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mch_manager_grant WHERE entity_no=?", Integer.class, s.entity()))
                .as("被拒的三下什么都没落").isZero();

        JsonNode ok = send(s.clerk(), s.store(), path, offlineBody(s.store(), "LG-OK", s.clerkNo(), s.managerNo()));
        assertThat(ok.path("code").asInt()).as(ok.toString()).isZero();
        assertThat(jdbc.queryForObject("SELECT requester_no FROM mch_manager_grant WHERE grant_no=?", String.class,
                ok.get("data").get("grantNo").asString())).isEqualTo(s.clerkNo());
    }

    // ---------------------------------------------------------------- 装配

    /** 给这个帐号在本店设 PIN（同时写下名册下发的离线核验资料）；主体的 PIN 开关不用开，设定照常保存 */
    private void setPin(Shop s, String accountNo) {
        assertThat(pins.save(new PosStaffPinService.Scope("MAIN", s.entity(), s.store(), "MCH", accountNo), "2580", null)
                .outcome()).isEqualTo(PosStaffPinService.Outcome.SAVED);
    }

    private static String offlineBody(String store, String localId, String requester, String approver) {
        return "{\"storeNo\":\"" + store + "\",\"grantLocalId\":\"" + localId + "\",\"perm\":\"" + BizPerms.PAY_REFUND
                + "\",\"requesterNo\":\"" + requester + "\",\"approverNo\":\"" + approver
                + "\",\"at\":\"2026-12-13T01:02:03Z\",\"orderNo\":\"OD-OFF-1\"}";
    }

    private static void assertReason(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizDetailedException.class, e -> {
            assertThat(e.errorCode().code()).isEqualTo(70103);
            assertThat(e.details()).containsEntry("reason", reason);
        });
    }

    private JsonNode issue(String token, String store, String perm, String requester, String method, String principal,
                           String credential) throws Exception {
        return send(token, store, "/biz/auth/manager-grants", json.writeValueAsString(Map.of("storeNo", store,
                "perm", perm, "requesterNo", requester, "method", method, "principal", principal, "credential", credential)));
    }

    private JsonNode send(String token, String store, String path, String body) throws Exception {
        return json.readTree(mvc().perform(post(path).header("Authorization", "Bearer " + token).header("X-Store-No", store)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getContentAsString());
    }

    private JsonNode contextAt(String token, String storeNo) throws Exception {
        return data(mvc().perform(get("/biz/context").header("Authorization", "Bearer " + token).header("X-Store-No", storeNo))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString());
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
