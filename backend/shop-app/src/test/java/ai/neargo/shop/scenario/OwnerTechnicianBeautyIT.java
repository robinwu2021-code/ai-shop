package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.support.MerchantApplications;
import ai.neargo.shop.support.TestLogin;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 宿主装上美业插件（真 MySQL），店主用自己的会话调美业「我的任务」：没绑回 10403，绑到本人的技师记录后放行，
 * 停用这位技师后又回 10403（TDD-店主兼任技师绑定 AC3、AC4、AC5）。
 *
 * <p>跑法同 {@link BeautyReceptionIdentityIT}：{@code SHOP_TEST_DB=mysql}、{@code -Pbeauty-embedded}、
 * {@code -Dbeauty.reception.test.native=true}。
 */
@SpringBootTest(properties = {"shop.beauty.enabled=true", "shop.beauty.deployment=embedded",
        "shop.member.guest.credential-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="})
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "beauty.reception.test.native", matches = "true")
class OwnerTechnicianBeautyIT {
    private static final String INDUSTRY = "shopt_own_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);

    @Autowired private OtpStore otpStore;
    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static DriverManagerDataSource mysql(String database) {
        return new DriverManagerDataSource(env("SHOP_TEST_MYSQL_URL", "jdbc:mysql://127.0.0.1:"
                + env("SHOP_TEST_MYSQL_PORT", "3499")) + "/" + database
                + "?useSSL=false&allowPublicKeyRetrieval=true&connectionTimeZone=UTC",
                env("SHOP_TEST_MYSQL_USER", "root"), env("SHOP_TEST_MYSQL_PASSWORD", "shoptest"));
    }

    @DynamicPropertySource
    static void industryDatabase(DynamicPropertyRegistry registry) {
        new JdbcTemplate(mysql("")).execute("CREATE DATABASE " + INDUSTRY + " CHARACTER SET utf8mb4");
        var source = mysql(INDUSTRY);
        new ResourceDatabasePopulator(new FileSystemResource("../../backend-plugins/shop-industry-beauty/"
                + "beauty-core/src/test/resources/db/n_industry/V1__industry_design.sql")).execute(source);
        registry.add("shop.datasources.n_industry.url", source::getUrl);
        registry.add("shop.datasources.n_industry.username", source::getUsername);
        registry.add("shop.datasources.n_industry.password", source::getPassword);
        registry.add("shop.modules.industry.datasource", () -> "n_industry");
    }

    @AfterAll
    static void dropIndustryDatabase() {
        new JdbcTemplate(mysql("")).execute("DROP DATABASE IF EXISTS " + INDUSTRY);
    }

    @Test
    void ownerReachesHisTasksOnlyWhileLinkedToAnActiveTechnician() throws Exception {
        String token = owner("18700292001");
        String entity = send(get("/biz/context"), token, null).path("data").path("merchantNo").asString();
        String store = jdbc.queryForObject("SELECT store_no FROM mch_store WHERE entity_no=?", String.class, entity);
        String account = jdbc.queryForObject("SELECT mch_account_no FROM mch_account WHERE entity_no=? AND is_owner=1",
                String.class, entity);
        JsonNode person = ok(send(post("/biz/personnel"), token, "{\"displayName\":\"店主\",\"assignment\":{"
                + "\"expectedRevision\":0,\"storeNo\":\"" + store + "\",\"validFrom\":\""
                + Instant.now().minus(1, ChronoUnit.DAYS) + "\",\"publicVisible\":true,\"sortOrder\":0,"
                + "\"positions\":[\"TECHNICIAN\"]}}"));
        assertThat(mine(token).path("code").asInt()).isEqualTo(ErrorCode.FORBIDDEN.code());

        JsonNode linked = ok(send(post("/biz/personnel/account-links"), token, "{\"personnelNo\":\""
                + person.path("personnelNo").asString() + "\",\"expectedRevision\":" + person.path("revision").asLong()
                + ",\"accountNo\":\"" + account + "\"}"));
        assertThat(ok(mine(token)).isArray()).isTrue();

        ok(send(post("/biz/personnel/status-changes"), token, "{\"personnelNo\":\""
                + person.path("personnelNo").asString() + "\",\"expectedRevision\":" + linked.path("revision").asLong()
                + ",\"status\":\"SUSPENDED\",\"reason\":\"測試\"}"));
        assertThat(mine(token).path("code").asInt()).isEqualTo(ErrorCode.FORBIDDEN.code());
        assertThat(send(get("/biz/context"), token, null).path("code").asInt(-1)).isZero();
    }

    /** TDD-美业我的任务拒绝原因：真实接口的五种拒绝。HTTP 200、10403 不变，原因在 {@code data.reason}。 */
    @Test
    void everyRefusalSaysWhy() throws Exception {
        String token = owner("18700292002");
        String entity = send(get("/biz/context"), token, null).path("data").path("merchantNo").asString();
        String store = jdbc.queryForObject("SELECT store_no FROM mch_store WHERE entity_no=?", String.class, entity);
        String account = jdbc.queryForObject("SELECT mch_account_no FROM mch_account WHERE entity_no=? AND is_owner=1",
                String.class, entity);
        JsonNode person = ok(send(post("/biz/personnel"), token, "{\"displayName\":\"店主\",\"assignment\":{"
                + "\"expectedRevision\":0,\"storeNo\":\"" + store + "\",\"validFrom\":\""
                + Instant.now().minus(1, ChronoUnit.DAYS) + "\",\"publicVisible\":true,\"sortOrder\":0,"
                + "\"positions\":[\"TECHNICIAN\"]}}"));
        String personnelNo = person.path("personnelNo").asString();
        refused(mine(token), "ACCOUNT_NOT_LINKED");

        JsonNode linked = ok(send(post("/biz/personnel/account-links"), token, "{\"personnelNo\":\"" + personnelNo
                + "\",\"expectedRevision\":" + person.path("revision").asLong() + ",\"accountNo\":\"" + account
                + "\"}"));
        assertThat(ok(mine(token)).isArray()).isTrue();

        String assignment = "UPDATE mch_personnel_store SET %s WHERE personnel_no='" + personnelNo + "'";
        jdbc.update(assignment.formatted("valid_from='2099-01-01 00:00:00'"));
        refused(mine(token), "ASSIGNMENT_NOT_EFFECTIVE");
        jdbc.update(assignment.formatted("valid_from='2020-01-01 00:00:00',valid_to='2021-01-01 00:00:00'"));
        refused(mine(token), "ASSIGNMENT_NOT_EFFECTIVE");
        jdbc.update(assignment.formatted("valid_to=NULL,store_no='ELSEWHERE'"));
        refused(mine(token), "NOT_IN_STORE");
        jdbc.update(assignment.formatted("store_no='" + store + "'"));

        ok(send(post("/biz/personnel/status-changes"), token, "{\"personnelNo\":\"" + personnelNo
                + "\",\"expectedRevision\":" + linked.path("revision").asLong()
                + ",\"status\":\"SUSPENDED\",\"reason\":\"測試\"}"));
        refused(mine(token), "STORE_PAUSED");

        String staff = ok(send(post("/biz/staff"), token, "{\"loginPhone\":\"18700292012\"}"))
                .path("mchAccountNo").asString();
        ok(send(post("/biz/staff/store"), token, "{\"mchAccountNo\":\"" + staff + "\",\"storeNo\":\"" + store
                + "\",\"role\":\"CLERK\"}"));
        refused(mine(TestLogin.merchantStaff(mvc(), json, otpStore, "18700292012")), "NO_PERMISSION");
    }

    private static void refused(JsonNode response, String reason) {
        assertThat(response.path("code").asInt()).as(response.toString()).isEqualTo(ErrorCode.FORBIDDEN.code());
        assertThat(response.path("data")).as(response.toString()).hasSize(1);
        assertThat(response.path("data").path("reason").asString()).isEqualTo(reason);
    }

    private JsonNode mine(String token) throws Exception {
        return send(get("/biz/x/beauty/service-task/mine"), token, null);
    }

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private String owner(String phone) throws Exception {
        String token = TestLogin.merchantOwner(mvc(), json, otpStore, phone);
        String applied = MerchantApplications.submit(mvc(), json, token, "{\"name\":\"店主自己做\","
                + "\"subject\":\"INDIVIDUAL_BIZ\",\"contactName\":\"张三\",\"contactPhone\":\"13900000000\","
                + "\"category\":\"食品\",\"serviceScope\":\"COMMUNITY\",\"communityNos\":[\"CM001\"]}");
        send(post("/ops/merchant/apply/" + json.readTree(applied).path("data").path("applyNo").asString() + "/audit"),
                TestLogin.admin(mvc(), json), "{\"approved\":true}");
        return TestLogin.merchantOwner(mvc(), json, otpStore, phone);
    }

    private static JsonNode ok(JsonNode response) {
        assertThat(response.path("code").asInt(-1)).as(response.toString()).isZero();
        return response.path("data");
    }

    private JsonNode send(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        request.header("Authorization", "Bearer " + token).header("Idempotency-Key", UUID.randomUUID().toString());
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        return json.readTree(mvc().perform(request).andReturn().getResponse().getContentAsString());
    }
}
