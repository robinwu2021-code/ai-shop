package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.merchant.service.impl.RolePointStore;
import ai.neargo.shop.support.TestLogin;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 员工读写门店设定：没有「门店管理」权限的人也读得到，能改哪几节按他的权限列。角色权限取自正式脚本 V8。 */
@SpringBootTest
@ActiveProfiles("test")
class StoreSettingsStaffFlowTest {
    private static final int ROLE_FORBIDDEN = 70006;
    private static final String SETTINGS = "/biz/store/settings";
    private static int seq;

    @Autowired private OtpStore otpStore;
    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private RolePointStore rolePoints;

    private MockMvc mvc;
    private String owner;
    private String entityNo;
    private String storeNo;

    @BeforeEach
    void openStore() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
        owner = TestLogin.merchantOwner(mvc, json, otpStore, nextPhone());
        entityNo = data(send(owner, post("/biz/merchant/quick-start"), "{\"storeName\":\"店长改营业时间\"}"))
                .get("merchantNo").asString();
        storeNo = jdbc.queryForObject("SELECT store_no FROM mch_store WHERE entity_no=?", String.class, entityNo);
    }

    @Test
    @DisplayName("★★★ 餐饮店长：读得到、存得了营业时间，连存两次不冲突；基本资料看不到入口也改不了")
    void foodManagerEditsHoursOnly() throws Exception {
        String manager = staff("FNB_MANAGER");
        JsonNode view = data(send(manager, get(SETTINGS), null));
        assertThat(actions(view)).containsExactly("EDIT_HOURS");

        JsonNode saved = data(send(manager, post(SETTINGS + "/hours"), hours(view, "10:00-20:00")));
        assertThat(saved.get("profile").get("openHours").asString()).isEqualTo("10:00-20:00");
        assertThat(actions(saved)).containsExactly("EDIT_HOURS");
        JsonNode again = data(send(manager, post(SETTINGS + "/hours"), hours(saved, "11:00-21:00")));
        assertThat(again.get("profile").get("openHours").asString()).isEqualTo("11:00-21:00");

        assertThat(code(manager, post(SETTINGS + "/basic"), basic(again))).isEqualTo(ROLE_FORBIDDEN);
        assertThat(storeName()).isEqualTo("店长改营业时间");
    }

    @Test
    @DisplayName("★★ 餐饮收银员：读得到，没有一节能改，直接调保存也被拒")
    void foodCashierReadsOnly() throws Exception {
        String cashier = staff("FNB_CASHIER");
        JsonNode view = data(send(cashier, get(SETTINGS), null));
        assertThat(view.get("profile").get("name").asString()).isEqualTo("店长改营业时间");
        assertThat(actions(view)).isEmpty();
        assertThat(code(cashier, post(SETTINGS + "/hours"), hours(view, "10:00-20:00"))).isEqualTo(ROLE_FORBIDDEN);
        assertThat(code(cashier, post(SETTINGS + "/basic"), basic(view))).isEqualTo(ROLE_FORBIDDEN);
    }

    @Test
    @DisplayName("老板：每一节都能改，照旧")
    void ownerEditsEverything() throws Exception {
        JsonNode view = data(send(owner, get(SETTINGS), null));
        assertThat(actions(view)).contains("EDIT_BASIC", "EDIT_CONTACT", "EDIT_HOURS");
        JsonNode saved = data(send(owner, post(SETTINGS + "/basic"), basic(view)));
        assertThat(saved.get("profile").get("name").asString()).isEqualTo("改过的店名");
        data(send(owner, post(SETTINGS + "/hours"), hours(saved, "09:00-18:00")));
    }

    /** 建一名员工、让他在这家店担任 V8 里的这个角色，返回他登录后的令牌。 */
    private String staff(String template) throws Exception {
        String phone = nextPhone();
        String accountNo = data(send(owner, post("/biz/staff"), "{\"loginPhone\":\"" + phone + "\"}"))
                .get("mchAccountNo").asString();
        data(send(owner, post("/biz/staff/store"), "{\"mchAccountNo\":\"" + accountNo + "\",\"storeNo\":\"" + storeNo
                + "\",\"role\":\"CLERK\",\"granted\":true}"));
        Set<String> perms = permsInV8(template);
        jdbc.update("INSERT INTO mch_role(tenant_no, entity_no, role_code, name, builtin, perms,"
                + " created_at, updated_at) VALUES('MAIN', ?, ?, ?, 0, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                entityNo, template, template, json.writeValueAsString(perms));
        rolePoints.replace(entityNo, template, perms);
        assertThat(jdbc.update("UPDATE mch_grant SET role_code=?"
                + " WHERE actor_no=? AND resource_no=? AND grant_kind='ROLE'",
                template, "MCH:" + accountNo, storeNo)).isEqualTo(1);
        return TestLogin.merchantStaff(mvc, json, otpStore, phone);
    }

    private static Set<String> permsInV8(String template) throws IOException {
        String sql = new ClassPathResource("db/n_base/V8__food_role_templates.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        Set<String> perms = Pattern.compile("SELECT '" + template + "' AS code,'([a-z:]+)' AS perm").matcher(sql)
                .results().map(m -> m.group(1)).collect(Collectors.toSet());
        assertThat(perms).as(template + " 在 V8 里的权限").isNotEmpty();
        return perms;
    }

    private static synchronized String nextPhone() {
        return "1960016%04d".formatted(8100 + seq++);
    }

    private String hours(JsonNode view, String openHours) {
        return "{\"expectedVersion\":\"" + version(view, "HOURS") + "\",\"openHours\":\"" + openHours + "\"}";
    }

    private String basic(JsonNode view) {
        return "{\"expectedVersion\":\"" + version(view, "BASIC")
                + "\",\"name\":\"改过的店名\",\"address\":\"中山路 1 号\",\"addressDetail\":\"\"}";
    }

    private static String version(JsonNode view, String section) {
        return view.get("sectionVersions").get(section).asString();
    }

    private static List<String> actions(JsonNode view) {
        return view.get("allowedActions").valueStream().map(JsonNode::asString).toList();
    }

    private String storeName() {
        return jdbc.queryForObject("SELECT name FROM mch_store WHERE store_no=?", String.class, storeNo);
    }

    private int code(String token, MockHttpServletRequestBuilder request, String body) throws Exception {
        return send(token, request, body).get("code").asInt();
    }

    private JsonNode send(String token, MockHttpServletRequestBuilder request, String body) throws Exception {
        request.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON);
        if (storeNo != null) { request.header("X-Store-No", storeNo); }
        if (body != null) { request.content(body); }
        return json.readTree(mvc.perform(request).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static JsonNode data(JsonNode response) {
        assertThat(response.get("code").asInt()).as(response.toString()).isZero();
        return response.get("data");
    }
}
