package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.merchant.dto.PersonnelChangeVO;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.entity.MchPersonnel;
import ai.neargo.shop.merchant.service.OwnershipTransferService;
import ai.neargo.shop.merchant.service.impl.PersonnelServiceImpl;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort.LinkState;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort.Observation;
import ai.neargo.shop.spi.security.DelegatedIdentity;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import ai.neargo.shop.support.MerchantApplications;
import ai.neargo.shop.support.TestLogin;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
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

/** TDD-店主兼任技师绑定：店主把自己的账号绑到本人那条技师记录，走真实接口、权限与登录。人员的带锁查询 H2 不认，要真 MySQL。 */
@EnabledIfEnvironmentVariable(named = "SHOP_TEST_DB", matches = "mysql")
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("店主兼任技师")
class OwnerTechnicianLinkFlowTest {
    @Autowired private OtpStore otpStore;
    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PersonnelOperatorFactsPort operators;
    @Autowired private OwnershipTransferService ownershipTransfer;

    /** 一家店：店主令牌、主体、门店、店主账号号。 */
    private record Shop(String phone, String token, String entity, String store, String account) { }

    @Test
    @DisplayName("AC1、AC3、AC4、AC7、AC9 店主绑到本人后认得出是哪位技师；解绑后认不出；权限与登录都不变")
    void ownerLinksAndUnlinksHimself() throws Exception {
        Shop shop = shop("18700291001");
        JsonNode person = personnel(shop, "阿店");
        // 没绑也要有这个键：App 靠它分辨「没绑」和「旧后端」
        assertThat(person.path("account").isNull()).isTrue();
        assertThat(listed(shop, no(person)).path("account").isNull()).isTrue();
        String before = perms(shop.token);
        assertThat(operator(shop).state()).isEqualTo(LinkState.UNLINKED);

        JsonNode linked = ok(link(shop, person, shop.account));

        assertThat(linked.path("accountNo").asString()).isEqualTo(shop.account);
        assertThat(operator(shop).personnel().personnelNo()).isEqualTo(no(person));
        JsonNode account = listed(shop, no(person)).path("account");
        assertThat(account.path("accountNo").asString()).isEqualTo(shop.account);
        assertThat(account.path("owner").asBoolean()).isTrue();
        assertThat(account.path("status").asString()).isEqualTo(MchAccount.ACTIVE);
        assertThat(account.toString()).doesNotContain(shop.phone);
        assertThat(perms(shop.token)).isEqualTo(before).contains("*");

        ok(link(shop, linked, null));

        assertThat(operator(shop).state()).isEqualTo(LinkState.UNLINKED);
        assertThat(listed(shop, no(person)).path("account").isNull()).isTrue();
        assertThat(perms(shop.token)).isEqualTo(before);
        assertThat(perms(TestLogin.merchantOwner(mvc(), json, otpStore, shop.phone))).isEqualTo(before);
    }

    @Test
    @DisplayName("AC5 停用绑了店主的技师：店主仍能登录、权限不变，只是不能再当技师；恢复后马上能")
    void suspendingTheOwnerTechnicianKeepsTheOwnerSignedIn() throws Exception {
        Shop shop = shop("18700291002");
        String before = perms(shop.token);
        JsonNode linked = ok(link(shop, personnel(shop, "阿店"), shop.account));

        JsonNode stopped = ok(status(shop, linked, MchPersonnel.SUSPENDED));

        assertThat(stopped.path("status").asString()).isEqualTo(MchPersonnel.SUSPENDED);
        assertThat(stopped.path("accountDisabled").asBoolean()).isFalse();
        assertThat(stopped.path("accountEffect").asString()).isEqualTo(PersonnelChangeVO.OWNER_ACCOUNT_KEPT);
        assertThat(accountStatus(shop.account)).isEqualTo(MchAccount.ACTIVE);
        assertThat(perms(shop.token)).as("停用前的会话还在").isEqualTo(before);
        assertThat(perms(TestLogin.merchantOwner(mvc(), json, otpStore, shop.phone))).isEqualTo(before);
        assertThat(operator(shop).state()).isEqualTo(LinkState.SUSPENDED);

        ok(status(shop, stopped, MchPersonnel.ACTIVE));
        assertThat(operator(shop).personnel().personnelNo()).isEqualTo(no(linked));
    }

    @Test
    @DisplayName("AC5、AC11 店主的技师记录离职后，先解绑再绑到新的一条")
    void ownerRelinksAfterHisRecordLeft() throws Exception {
        Shop shop = shop("18700291003");
        JsonNode left = ok(status(shop, ok(link(shop, personnel(shop, "舊紀錄"), shop.account)), MchPersonnel.LEFT));
        assertThat(left.path("accountEffect").asString()).isEqualTo(PersonnelChangeVO.OWNER_ACCOUNT_KEPT);
        JsonNode fresh = personnel(shop, "新紀錄");

        JsonNode refused = link(shop, fresh, shop.account);
        refused(refused, ErrorCode.CONFLICT, PersonnelServiceImpl.ACCOUNT_LINKED_ELSEWHERE);
        assertThat(refused.path("data").path("linkedPersonnelNo").asString()).isEqualTo(no(left));
        assertThat(refused.path("data").path("linkedPersonnelName").asString()).isEqualTo("舊紀錄");

        // 员工列表给出占着账号的人和解绑要带的版本
        JsonNode occupying = staff(shop, shop.account).path("linkedPersonnel");
        assertThat(occupying.path("status").asString()).isEqualTo(MchPersonnel.LEFT);
        ok(link(shop, occupying, null));
        ok(link(shop, fresh, shop.account));
        assertThat(operator(shop).personnel().personnelNo()).isEqualTo(no(fresh));
    }

    @Test
    @DisplayName("AC2、AC6、AC8、AC10 员工账号照旧：非店主不能绑、停用连带停账号，每种拒绝都有原因")
    void employeesKeepTheOldRulesAndRefusalsSayWhy() throws Exception {
        Shop shop = shop("18700291004");
        String employee = addStaff(shop, "18700291014");
        JsonNode first = personnel(shop, "技師一");
        JsonNode second = personnel(shop, "技師二");
        assertThat(staff(shop, shop.account).path("isOwner").asBoolean()).isTrue();
        assertThat(staff(shop, employee).path("linkedPersonnel").isMissingNode()).isTrue();

        refused(link(shop, first, "NO-SUCH"), ErrorCode.NOT_FOUND, PersonnelServiceImpl.ACCOUNT_NOT_FOUND);
        Shop other = shop("18700291005");
        refused(link(shop, first, other.account), ErrorCode.NOT_FOUND, PersonnelServiceImpl.ACCOUNT_NOT_FOUND);

        JsonNode linked = ok(link(shop, first, employee));
        assertThat(staff(shop, employee).path("linkedPersonnel").path("personnelNo").asString()).isEqualTo(no(first));
        refused(link(shop, first, employee), ErrorCode.CONFLICT, PersonnelServiceImpl.REVISION_CHANGED);
        refused(link(shop, second, employee), ErrorCode.CONFLICT, PersonnelServiceImpl.ACCOUNT_LINKED_ELSEWHERE);

        String manager = TestLogin.merchantStaff(mvc(), json, otpStore, "18700291014");
        assertThat(linkAs(manager, shop, second, employee).path("code").asInt()).isNotZero();

        JsonNode stopped = ok(status(shop, linked, MchPersonnel.SUSPENDED));
        assertThat(stopped.path("accountDisabled").asBoolean()).isTrue();
        assertThat(stopped.path("accountEffect").asString()).isEqualTo(PersonnelChangeVO.ACCOUNT_DISABLED);
        assertThat(accountStatus(employee)).isEqualTo(MchAccount.DISABLED);
        refused(link(shop, stopped, shop.account), ErrorCode.CONFLICT, PersonnelServiceImpl.PERSONNEL_SUSPENDED);
        refused(link(shop, second, employee), ErrorCode.BAD_REQUEST, PersonnelServiceImpl.ACCOUNT_DISABLED);
        JsonNode left = ok(status(shop, stopped, MchPersonnel.LEFT));
        refused(link(shop, left, shop.account), ErrorCode.CONFLICT, PersonnelServiceImpl.PERSONNEL_LEFT);
    }

    @Test
    @DisplayName("AC12 店主移转：绑定不动；停用新店主的技师不停他的账号，停用原店主的照员工处理")
    void transferKeepsLinksAndJudgesTheOwnerOfTheDay() throws Exception {
        Shop shop = shop("18700291006");
        String successor = addStaff(shop, "18700291016");
        JsonNode mine = ok(link(shop, personnel(shop, "原店主"), shop.account));
        JsonNode his = ok(link(shop, personnel(shop, "新店主"), successor));

        ownershipTransfer.transfer(shop.entity, successor, "SYS:test");

        Shop now = new Shop("18700291016", TestLogin.merchantOwner(mvc(), json, otpStore, "18700291016"),
                shop.entity, shop.store, successor);
        assertThat(operator(now).personnel().personnelNo()).isEqualTo(no(his));
        assertThatThrownBy(() -> operator(shop)).as("原店主没有技师角色").isInstanceOf(BizException.class);
        assertThat(ok(status(now, his, MchPersonnel.SUSPENDED)).path("accountEffect").asString())
                .isEqualTo(PersonnelChangeVO.OWNER_ACCOUNT_KEPT);
        assertThat(ok(status(now, mine, MchPersonnel.SUSPENDED)).path("accountEffect").asString())
                .isEqualTo(PersonnelChangeVO.ACCOUNT_DISABLED);
        assertThat(accountStatus(successor)).isEqualTo(MchAccount.ACTIVE);
        assertThat(accountStatus(shop.account)).isEqualTo(MchAccount.DISABLED);
    }

    // ------------------------------------------------------------------ 夹具

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private Shop shop(String phone) throws Exception {
        String token = TestLogin.merchantOwner(mvc(), json, otpStore, phone);
        String applied = MerchantApplications.submit(mvc(), json, token, "{\"name\":\"店" + phone
                + "\",\"subject\":\"INDIVIDUAL_BIZ\",\"contactName\":\"张三\",\"contactPhone\":\"13900000000\","
                + "\"category\":\"食品\",\"serviceScope\":\"COMMUNITY\",\"communityNos\":[\"CM001\"]}");
        mvc().perform(post("/ops/merchant/apply/" + json.readTree(applied).path("data").path("applyNo").asString()
                + "/audit").header("Authorization", "Bearer " + TestLogin.admin(mvc(), json))
                .contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"));
        token = TestLogin.merchantOwner(mvc(), json, otpStore, phone);
        String entity = read("/biz/context", token).path("data").path("merchantNo").asString();
        return new Shop(phone, token, entity,
                jdbc.queryForObject("SELECT store_no FROM mch_store WHERE entity_no=?", String.class, entity),
                jdbc.queryForObject("SELECT mch_account_no FROM mch_account WHERE entity_no=? AND is_owner=1",
                        String.class, entity));
    }

    private JsonNode personnel(Shop shop, String name) throws Exception {
        return ok(write("/biz/personnel", shop.token, "{\"displayName\":\"" + name
                + "\",\"assignment\":{\"expectedRevision\":0,\"storeNo\":\"" + shop.store + "\",\"validFrom\":\""
                + Instant.now().minus(1, ChronoUnit.DAYS) + "\",\"publicVisible\":true,\"sortOrder\":0,"
                + "\"positions\":[\"TECHNICIAN\"]}}"));
    }

    private JsonNode link(Shop shop, JsonNode person, String account) throws Exception {
        return linkAs(shop.token, shop, person, account);
    }

    private JsonNode linkAs(String token, Shop shop, JsonNode person, String account) throws Exception {
        return write("/biz/personnel/account-links", token, "{\"personnelNo\":\"" + no(person)
                + "\",\"expectedRevision\":" + person.path("revision").asLong() + ",\"accountNo\":"
                + (account == null ? "null" : "\"" + account + "\"") + "}");
    }

    private JsonNode status(Shop shop, JsonNode person, String status) throws Exception {
        return write("/biz/personnel/status-changes", shop.token, "{\"personnelNo\":\"" + no(person)
                + "\",\"expectedRevision\":" + person.path("revision").asLong() + ",\"status\":\"" + status
                + "\",\"reason\":\"測試\"}");
    }

    private JsonNode listed(Shop shop, String personnelNo) throws Exception {
        return find(ok(read("/biz/personnel?page=1&size=100", shop.token)).path("records"), "personnelNo", personnelNo);
    }

    private JsonNode staff(Shop shop, String account) throws Exception {
        return find(ok(read("/biz/staff", shop.token)), "mchAccountNo", account);
    }

    private static JsonNode find(JsonNode rows, String field, String value) {
        return StreamSupport.stream(rows.spliterator(), false)
                .filter(row -> value.equals(row.path(field).asString())).findFirst().orElseThrow();
    }

    private String addStaff(Shop shop, String phone) throws Exception {
        return ok(write("/biz/staff", shop.token, "{\"loginPhone\":\"" + phone + "\"}")).path("mchAccountNo").asString();
    }

    /** 美业开工认人的那一问，用店主自己的会话身份（登录人号）。 */
    private Observation operator(Shop shop) {
        String login = jdbc.queryForObject("SELECT login_no FROM mch_account WHERE mch_account_no=?", String.class,
                shop.account);
        return DelegatedIdentityContext.call(new DelegatedIdentity("MAIN", "MERCHANT", "USR", login),
                () -> operators.current(new PersonnelOperatorFactsPort.Query(new MerchantOperatorAccessPort.Query("MAIN",
                        shop.entity, shop.store, login, "MERCHANT", "USR", BizPerms.SERVICE_TASK_SELF))));
    }

    private String perms(String token) throws Exception {
        return ok(read("/biz/context", token)).path("perms").toString();
    }

    private String accountStatus(String account) {
        return jdbc.queryForObject("SELECT status FROM mch_account WHERE mch_account_no=?", String.class, account);
    }

    private static String no(JsonNode person) {
        return person.path("personnelNo").asString();
    }

    private static JsonNode ok(JsonNode response) {
        assertThat(response.path("code").asInt(-1)).as(response.toString()).isZero();
        return response.path("data");
    }

    private static void refused(JsonNode response, ErrorCode code, String reason) {
        assertThat(response.path("code").asInt()).as(response.toString()).isEqualTo(code.code());
        assertThat(response.path("data").path("reason").asString()).isEqualTo(reason);
    }

    private JsonNode read(String path, String token) throws Exception {
        return json.readTree(mvc().perform(get(path).header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString());
    }

    private JsonNode write(String path, String token, String body) throws Exception {
        return json.readTree(mvc().perform(post(path).header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andReturn().getResponse().getContentAsString());
    }
}
