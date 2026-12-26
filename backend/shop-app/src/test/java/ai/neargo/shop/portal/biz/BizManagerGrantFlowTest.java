package ai.neargo.shop.portal.biz;

import ai.neargo.shop.support.MerchantApplications;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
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
    @DisplayName("绑了单号与减额的授权单只能给那一张单打折：单号不同、减得更多都拒，拒了不算用掉；也不能拿去退款")
    void boundGrantCoversOnlyThatOrderUpToTheApprovedAmount() throws Exception {
        Shop s = shop("18700310061", "18700310062", "18700310063");
        String perm = BizPerms.ORDER_REPRICE;
        String grantNo = bound(s, "CK-1", 500);

        assertReason(() -> grants.consume(s.entity(), s.store(), grantNo, perm, s.clerkNo(), "K1"), "MISMATCH");
        assertReason(() -> discount(s, grantNo, s.managerNo(), "K1", "CK-1", 500), "MISMATCH");
        assertReason(() -> discount(s, grantNo, s.clerkNo(), "K1", "CK-2", 500), "ORDER_MISMATCH");
        assertReason(() -> discount(s, grantNo, s.clerkNo(), "K1", "ck-1", 500), "ORDER_MISMATCH");
        assertReason(() -> discount(s, grantNo, s.clerkNo(), "K1", "CK-1", 501), "AMOUNT_EXCEEDED");
        assertThat(jdbc.queryForObject("SELECT consumed_at_ms FROM mch_manager_grant WHERE grant_no=?", Long.class, grantNo))
                .as("被拒几次都不算用掉").isNull();

        assertThat(discount(s, grantNo, s.clerkNo(), "K1", "CK-1", 450).approverNo()).isEqualTo(s.ownerNo());
        assertThat(discount(s, grantNo, s.clerkNo(), "K1", "CK-1", 450).approverNo()).as("同一次结帐重送").isEqualTo(s.ownerNo());
        assertReason(() -> discount(s, grantNo, s.clerkNo(), "K1", "CK-2", 450), "ORDER_MISMATCH");
        assertReason(() -> discount(s, grantNo, s.clerkNo(), "K1", "CK-1", 501), "AMOUNT_EXCEEDED");
        assertReason(() -> discount(s, grantNo, s.clerkNo(), "K2", "CK-1", 450), "USED");

        String late = bound(s, "CK-1", 500);
        jdbc.update("UPDATE mch_manager_grant SET expires_at_ms=1 WHERE grant_no=?", late);
        assertReason(() -> discount(s, late, s.clerkNo(), "K3", "CK-1", 500), "EXPIRED");
    }

    @Test
    @DisplayName("没绑单号与减额的授权单不能打折，退款照旧能用；只带一个、减额不是正数回 10400")
    void unboundGrantCannotDiscountAndABindingNeedsBothFields() throws Exception {
        Shop s = shop("18700310071", "18700310072", "18700310073");
        String plain = issue(s.clerk(), s.store(), BizPerms.ORDER_REPRICE, s.clerkNo(), "PASSWORD", s.phone(), OWNER_PASSWORD)
                .get("data").get("grantNo").asString();
        assertReason(() -> discount(s, plain, s.clerkNo(), "K1", "CK-1", 1), "UNBOUND");
        assertThat(grants.consume(s.entity(), s.store(), plain, BizPerms.ORDER_REPRICE, s.clerkNo(), "K1").approverNo())
                .isEqualTo(s.ownerNo());
        for (Map<String, Object> half : List.<Map<String, Object>>of(Map.of("orderNo", "CK-1"), Map.of("amountMinor", 500),
                Map.of("orderNo", "CK-1", "amountMinor", 0), Map.of("orderNo", " ", "amountMinor", 500))) {
            JsonNode refused = issue(s, half);
            assertThat(refused.path("code").asInt()).as("%s → %s", half, refused).isEqualTo(10400);
        }
    }

    @Test
    @DisplayName("同一张授权单两个请求同时核销，只成一个")
    void onlyOneOfTwoConcurrentRequestsUsesTheGrant() throws Exception {
        Shop s = shop("18700310081", "18700310082", "18700310083");
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 10; round++) {
                String grantNo = bound(s, "CK-1", 500);
                var together = new CyclicBarrier(2);
                var calls = new ArrayList<Future<String>>();
                for (String key : List.of("K1", "K2")) {
                    calls.add(pool.submit(() -> {
                        together.await();
                        try {
                            discount(s, grantNo, s.clerkNo(), key, "CK-1", 500);
                            return key;
                        } catch (BizDetailedException refused) {
                            return String.valueOf(refused.details().get("reason"));
                        }
                    }));
                }
                var results = List.of(calls.get(0).get(), calls.get(1).get());
                assertThat(results).as("第 %s 轮", round).containsOnlyOnce("USED");
                String winner = results.stream().filter(r -> !"USED".equals(r)).findFirst().orElseThrow();
                assertThat(jdbc.queryForObject("SELECT consumed_by FROM mch_manager_grant WHERE grant_no=?", String.class,
                        grantNo)).isEqualTo(winner);
            }
        }
    }

    @Test
    @DisplayName("在事务里核销，中途被用掉：是自己这一单用的放行，是别人用的回 USED，不说成过期")
    void insideATransactionTheLatestUseCounts() throws Exception {
        Shop s = shop("18700310091", "18700310092", "18700310093");
        String grantNo = bound(s, "CK-1", 500);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        try (var other = Executors.newSingleThreadExecutor()) {
            tx.executeWithoutResult(status -> {
                // 先读一次，让本事务的快照停在「没用过」
                assertReason(() -> discount(s, grantNo, s.clerkNo(), "K1", "CK-1", 501), "AMOUNT_EXCEEDED");
                assertThatCode(() -> other.submit(() -> discount(s, grantNo, s.clerkNo(), "K1", "CK-1", 500)).get())
                        .doesNotThrowAnyException();
                assertThat(discount(s, grantNo, s.clerkNo(), "K1", "CK-1", 500).approverNo()).isEqualTo(s.ownerNo());
                assertReason(() -> discount(s, grantNo, s.clerkNo(), "K2", "CK-1", 500), "USED");
            });
        }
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
    @DisplayName("PIN 授权的店长员工号要一字不差：换个大小写不能绕过连错 5 次的锁，也不能记成另一个批准人")
    void anApproverNoInAnotherCaseIsRefused() throws Exception {
        Shop s = shop("18700310101", "18700310102", "18700310103");
        jdbc.update("UPDATE mch_entity SET pos_pin_enabled=1 WHERE entity_no=?", s.entity());
        setPin(s, s.managerNo());
        String other = s.managerNo().toLowerCase(Locale.ROOT);
        assertThat(other).isNotEqualTo(s.managerNo());

        for (int i = 0; i < 5; i++) {
            assertThat(issue(s.clerk(), s.store(), BizPerms.PAY_REFUND, s.clerkNo(), "PIN", s.managerNo(), "999" + i)
                    .path("code").asInt()).isEqualTo(10456);
        }
        assertThat(issue(s.clerk(), s.store(), BizPerms.PAY_REFUND, s.clerkNo(), "PIN", s.managerNo(), "2580")
                .path("code").asInt()).as("锁住了").isEqualTo(70104);
        JsonNode around = issue(s.clerk(), s.store(), BizPerms.PAY_REFUND, s.clerkNo(), "PIN", other, "2580");
        assertThat(around.path("code").asInt()).as(around.toString()).isEqualTo(10456);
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

    private JsonNode issue(Shop s, Map<String, Object> binding) throws Exception {
        var body = new HashMap<String, Object>(Map.of("storeNo", s.store(), "perm", BizPerms.ORDER_REPRICE,
                "requesterNo", s.clerkNo(), "method", "PASSWORD", "principal", s.phone(), "credential", OWNER_PASSWORD));
        body.putAll(binding);
        return send(s.clerk(), s.store(), "/biz/auth/manager-grants", json.writeValueAsString(body));
    }

    /** 老板批准给这张单打折，最多减这么多 */
    private String bound(Shop s, String orderNo, long amountMinor) throws Exception {
        JsonNode issued = issue(s, Map.of("orderNo", orderNo, "amountMinor", amountMinor));
        assertThat(issued.path("code").asInt()).as(issued.toString()).isZero();
        return issued.get("data").get("grantNo").asString();
    }

    private ManagerGrantPort.Approval discount(Shop s, String grantNo, String requester, String usedBy, String orderNo,
            long amountMinor) {
        return grants.consumeFor(s.entity(), s.store(), grantNo, BizPerms.ORDER_REPRICE, requester, usedBy, orderNo,
                amountMinor);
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
