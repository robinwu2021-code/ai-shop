package ai.neargo.shop.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ai.neargo.commerce.api.common.CommerceModel;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.OtpStore;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 手持收银机离线同步：方案状态、员工名册、门店快照（TDD-手持收银机离线同步-第一批 §5）。
 */
@SpringBootTest(
        properties = {
            "shop.auth.token-store=db",
            "shop.pos-pin.pepper=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "shop.sms.stub=true",
            "shop.pos.staff-roster.new-min-version=3.0.0",
            "commerce.enabled=true",
            "commerce.access.active-key-id=test",
            "commerce.access.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "spring.autoconfigure.exclude=ai.neargo.common.security.SecurityAutoConfiguration,ai.neargo.common.security.SessionStoreAutoConfiguration,"
                + "ai.neargo.common.data.DataAutoConfiguration"
        })
@ActiveProfiles("test")
class StoreSyncFlowTest {
    /** 新版 Pocket 的版本号（≥ 配置的 shop.pos.staff-roster.new-min-version） */
    private static final String NEW_POCKET = "3.0.0 (20261213.1)";

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class TestPersistence {
        @org.springframework.context.annotation.Bean
        ai.neargo.commerce.core.spi.CommerceUnitOfWork uow(
                javax.sql.DataSource ds, org.springframework.transaction.PlatformTransactionManager manager) {
            return new ai.neargo.commerce.persistence.JdbcCommerceUnitOfWork(ds, manager);
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired OtpStore otp;
    @MockitoBean FoundationQueryFacade foundation;
    MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    // ------------------------------------------------------------------ fixture

    private String login(String phone) throws Exception {
        mvc.perform(post("/biz/auth/otp/send").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone\":\"" + phone + "\"}"));
        var body = mvc.perform(post("/biz/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"grantType\":\"PHONE_OTP\",\"principal\":\"" + phone + "\",\"agreed\":true,"
                                + "\"credential\":\"" + otp.peek(phone).orElseThrow() + "\"}"))
                .andReturn().getResponse().getContentAsString();
        JsonNode env = json.readTree(body);
        assertEquals(0, env.path("code").asInt(), body);
        return env.path("data").path("token").asText();
    }

    /** 店主快速开店后重新登录；回 {token, storeNo, entityNo} */
    private String[] owner(String phone) throws Exception {
        String first = login(phone);
        JsonNode profile = json.readTree(mvc.perform(post("/biz/merchant/quick-start")
                        .header("Authorization", "Bearer " + first).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeName\":\"Sync shop\"}"))
                .andReturn().getResponse().getContentAsString()).path("data");
        String store = profile.path("currentStoreNo").asText();
        assertFalse(store.isBlank(), profile.toString());
        String token = login(phone);
        String entity = call(token, store, get("/biz/context")).path("data").path("merchantNo").asText();
        return new String[] {token, store, entity};
    }

    private JsonNode call(String token, String store, MockHttpServletRequestBuilder req) throws Exception {
        req.header("Authorization", "Bearer " + token);
        if (store != null) req.header("X-Store-No", store);
        return json.readTree(mvc.perform(req).andReturn().getResponse().getContentAsString());
    }

    private JsonNode ok(String token, String store, MockHttpServletRequestBuilder req) throws Exception {
        JsonNode env = call(token, store, req);
        assertEquals(0, env.path("code").asInt(-1), env.toString());
        return env.path("data");
    }

    private static MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder req, String content) {
        return req.contentType(MediaType.APPLICATION_JSON).content(content);
    }

    private String addClerk(String[] o, String phone) throws Exception {
        String no = ok(o[0], o[1], body(post("/biz/staff"), "{\"loginPhone\":\"" + phone + "\"}"))
                .path("mchAccountNo").asText();
        ok(o[0], o[1], body(post("/biz/staff/" + no + "/store"),
                "{\"storeNo\":\"" + o[1] + "\",\"role\":\"CLERK\"}"));
        return no;
    }

    /** 商家录入的是线索（LEAD）；收银可挂的只有正式会员，这里直接转正以模拟本人已绑定账号 */
    private String enroll(String[] o, String phone, String remark) throws Exception {
        String no = ok(o[0], o[1], body(post("/biz/members"),
                "{\"phone\":\"" + phone + "\",\"remark\":\"" + remark + "\"}")).path("memberNo").asText();
        jdbc.update("update mbr_member set status='ACTIVE' where member_no=?", no);
        return no;
    }

    private static Set<String> texts(JsonNode array, String field) {
        Set<String> out = new HashSet<>();
        array.forEach(n -> out.add(n.path(field).asText()));
        return out;
    }

    // ------------------------------------------------------------------ AC1 / AC2

    @Test
    void plan_status_projects_subscription_and_staff_usage() throws Exception {
        String[] o = owner("15965030001");
        addClerk(o, "15965030002");
        var plan = new FoundationQueryFacade.Source("SRC1", "PURCHASE", "P1", "PV1", "PRO", "專業版", false,
                1L, 1_900_000_000_000L, null, List.of());
        when(foundation.subscription(any(), any())).thenReturn(new FoundationQueryFacade.Subscription(
                o[1], CommerceModel.values()[0], 1L, null, plan, List.of(plan), 1_800_000_000_000L, null, true, null));

        JsonNode s = ok(o[0], o[1], get("/biz/store/plan-status"));
        assertEquals("PRO", s.path("tier").asText());
        assertEquals("專業版", s.path("planName").asText());
        assertEquals(1_900_000_000_000L, s.path("expiresAt").asLong());
        assertEquals(1, s.path("usage").path("staff").asInt());
        assertEquals(1_800_000_000_000L, s.path("serverNow").asLong());
        assertTrue(s.path("quota").isMissingNode(), "没有额度配置就不回 quota，端上按档位默认值");
    }

    @Test
    void other_store_is_forbidden() throws Exception {
        String[] mine = owner("15965030011");
        String[] other = owner("15965030012");
        for (String path : List.of("/biz/store/plan-status", "/biz/store/staff-roster", "/biz/store/snapshots/members")) {
            JsonNode env = call(mine[0], other[1], get(path));
            assertNotEquals(0, env.path("code").asInt(0), path + " " + env);
            JsonNode mismatch = call(mine[0], mine[1], get(path).param("storeNo", other[1]));
            assertNotEquals(0, mismatch.path("code").asInt(0), path + " " + mismatch);
        }
    }

    // ------------------------------------------------------------------ AC3 / AC4

    @Test
    void roster_lists_store_staff_with_pin_flag_and_no_pin_material() throws Exception {
        String[] o = owner("15965030021");
        String clerk = addClerk(o, "15965030022");
        ok(o[0], o[1], body(put("/biz/auth/pos-pin/policy"), "{\"enabled\":true}"));
        ok(o[0], o[1], body(put("/biz/auth/pos-pin"), "{\"newPin\":\"2580\"}"));

        String raw = mvc.perform(get("/biz/store/staff-roster").header("X-App-Version", NEW_POCKET).header("Authorization", "Bearer " + o[0])
                .header("X-Store-No", o[1])).andReturn().getResponse().getContentAsString();
        JsonNode roster = json.readTree(raw).path("data");
        JsonNode staff = roster.path("staff");
        assertEquals(2, staff.size(), raw);
        JsonNode boss = staff.get(0);
        JsonNode c = staff.get(1);
        assertTrue(boss.path("owner").asBoolean());
        assertTrue(boss.path("pinSet").asBoolean(), raw);
        assertEquals(clerk, c.path("staffId").asText());
        assertEquals(clerk, c.path("staffNo").asText(), "staffNo 是 mch_account_no（06 号契约 §6.6）");
        assertTrue(roster.path("pinEnabled").asBoolean());
        assertEquals(roster.path("rosterVersion").asText(), roster.path("version").asText());
        assertEquals("CLERK", c.path("roleId").asText());
        assertFalse(c.path("pinSet").asBoolean());
        assertTrue(c.path("mustSetPin").asBoolean(), "主体开了锁屏、本人未设");
        assertFalse(roster.path("rosterVersion").asText().isBlank());
        String lower = raw.toLowerCase();
        for (String banned : List.of("verifier", "hash", "salt", "pepper", "pin_")) {
            assertFalse(lower.contains(banned), "名册不许出现 PIN 资料: " + banned);
        }
    }

    @Test
    void roster_is_empty_while_pin_is_off() throws Exception {
        String[] o = owner("15965030023");
        addClerk(o, "15965030024");
        JsonNode roster = ok(o[0], o[1], get("/biz/store/staff-roster").header("X-App-Version", NEW_POCKET));
        assertFalse(roster.path("pinEnabled").asBoolean(), "PIN 默认关（06 号契约 §6.9）");
        assertEquals(0, roster.path("staff").size(), roster.toString());
    }

    @Test
    void bound_device_gets_offline_pin_material_with_etag() throws Exception {
        String[] o = owner("15965030025");
        String clerk = addClerk(o, "15965030026");
        ok(o[0], o[1], body(put("/biz/auth/pos-pin/policy"), "{\"enabled\":true}"));
        ok(o[0], o[1], body(put("/biz/auth/pos-pin"), "{\"newPin\":\"2580\"}"));
        // 绑在本店的设备：走真实切店端点
        String device = "DEV-" + o[1];
        // 本类把 FoundationQueryFacade 换成了替身，切店成功后渲染新店上下文那一步会失败；这里只要绑定行
        call(o[0], o[1], body(post("/biz/devices/current/store").header("Idempotency-Key", "bind-" + o[1])
                .header("X-Device-Id", device), "{\"storeNo\":\"" + o[1] + "\"}"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mch_device_binding WHERE device_id=? AND store_no=?"
                + " AND status='BOUND'", Integer.class, device, o[1]));

        var res = mvc.perform(get("/biz/store/staff-roster").header("X-App-Version", NEW_POCKET).header("Authorization", "Bearer " + o[0])
                .header("X-Store-No", o[1]).header("X-Device-Id", device)).andReturn().getResponse();
        JsonNode staff = json.readTree(res.getContentAsString()).path("data").path("staff");
        JsonNode boss = staff.get(0);
        assertEquals("PBKDF2-SHA256", boss.path("pinAlgo").asText(), res.getContentAsString());
        assertEquals(310_000, boss.path("pinIterations").asInt());
        // 端上照同样参数算出来要一致：PIN 的 UTF-8、盐、31 万次、32 字节
        var spec = new javax.crypto.spec.PBEKeySpec("2580".toCharArray(),
                java.util.Base64.getDecoder().decode(boss.path("pinSalt").asText()), 310_000, 256);
        byte[] expected = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        assertEquals(java.util.Base64.getEncoder().encodeToString(expected), boss.path("pinHash").asText());
        JsonNode c = staff.get(1);
        assertEquals(clerk, c.path("staffNo").asText());
        assertTrue(c.path("pinHash").isMissingNode(), "没设 PIN 的人没有离线资料");

        String etag = res.getHeader("ETag");
        assertTrue(etag != null && etag.endsWith("-d\""), String.valueOf(etag));
        var again = mvc.perform(get("/biz/store/staff-roster").header("X-App-Version", NEW_POCKET).header("Authorization", "Bearer " + o[0])
                .header("X-Store-No", o[1]).header("X-Device-Id", device).header("If-None-Match", etag))
                .andReturn().getResponse();
        assertEquals(304, again.getStatus());
        assertEquals("", again.getContentAsString(), "304 不带信封");

        // 不是本店设备：照常给名册，但没有离线资料
        String other = ok(o[0], o[1], get("/biz/store/staff-roster").header("X-App-Version", NEW_POCKET).header("X-Device-Id", "DEV-ELSEWHERE")).toString();
        assertFalse(other.contains("pinHash"), other);
    }

    @Test
    void old_or_unversioned_pocket_gets_the_v2_roster_whatever_the_pin_switch() throws Exception {
        String[] o = owner("15965030027");
        String clerk = addClerk(o, "15965030028");
        String code = jdbc.queryForObject("SELECT employee_code FROM mch_account WHERE mch_account_no=?", String.class, clerk);
        for (String version : java.util.Arrays.asList("2.9.9", null)) {
            var req = get("/biz/store/staff-roster");
            if (version != null) req = req.header("X-App-Version", version);
            JsonNode roster = ok(o[0], o[1], req);
            assertEquals(2, roster.path("staff").size(), "PIN 关着也列全店（v2）: " + roster);
            assertTrue(roster.path("pinEnabled").isMissingNode(), roster.toString());
            assertTrue(roster.path("version").isMissingNode(), roster.toString());
            JsonNode c = roster.path("staff").get(1);
            assertEquals(clerk, c.path("staffId").asText());
            if (code == null) assertTrue(c.path("staffNo").isMissingNode(), c.toString());
            else assertEquals(code, c.path("staffNo").asText(), "旧版的 staffNo 是工号");
            assertTrue(c.path("employeeCode").isMissingNode(), c.toString());
        }
        // PIN 开着、设备绑在本店：旧版仍拿不到任何离线资料
        ok(o[0], o[1], body(put("/biz/auth/pos-pin/policy"), "{\"enabled\":true}"));
        ok(o[0], o[1], body(put("/biz/auth/pos-pin"), "{\"newPin\":\"2580\"}"));
        String device = "DEV-" + o[1];
        call(o[0], o[1], body(post("/biz/devices/current/store").header("Idempotency-Key", "bind-" + o[1])
                .header("X-Device-Id", device), "{\"storeNo\":\"" + o[1] + "\"}"));
        String old = ok(o[0], o[1], get("/biz/store/staff-roster").header("X-App-Version", "2.9.9")
                .header("X-Device-Id", device)).toString();
        assertFalse(old.contains("pinHash"), old);
        assertTrue(ok(o[0], o[1], get("/biz/store/staff-roster").header("X-App-Version", NEW_POCKET)
                .header("X-Device-Id", device)).toString().contains("pinHash"));
    }

    @Test
    void roster_permissions_match_custom_role_runtime() throws Exception {
        String[] o = owner("15965030031");
        ok(o[0], o[1], body(put("/biz/auth/pos-pin/policy"), "{\"enabled\":true}"));
        JsonNode role = ok(o[0], o[1], body(post("/biz/roles"),
                "{\"name\":\"收银\",\"perms\":[\"biz:order:create\",\"biz:order:view\"]}"));
        String clerkPhone = "15965030032";
        String no = ok(o[0], o[1], body(post("/biz/staff"), "{\"loginPhone\":\"" + clerkPhone + "\"}"))
                .path("mchAccountNo").asText();
        ok(o[0], o[1], body(post("/biz/staff/" + no + "/store"),
                "{\"storeNo\":\"" + o[1] + "\",\"role\":\"" + role.path("roleCode").asText() + "\"}"));
        String clerkToken = login(clerkPhone);

        Set<String> runtime = new HashSet<>();
        ok(clerkToken, o[1], get("/biz/context")).path("perms").forEach(p -> runtime.add(p.asText()));
        JsonNode roster = ok(o[0], o[1], get("/biz/store/staff-roster").header("X-App-Version", NEW_POCKET)).path("staff");
        JsonNode me = StreamSupport.stream(roster.spliterator(), false)
                .filter(n -> no.equals(n.path("staffId").asText())).findFirst().orElseThrow();
        Set<String> listed = new HashSet<>();
        me.path("permissions").forEach(p -> listed.add(p.asText()));
        assertFalse(listed.isEmpty());
        assertEquals(runtime, listed);
    }

    // ------------------------------------------------------------------ AC5–AC8

    @Test
    void snapshot_pages_cover_all_rows_once() throws Exception {
        String[] o = owner("15965030041");
        for (int i = 1; i <= 3; i++) enroll(o, "1596503005" + i, "M" + i);

        Set<String> seen = new HashSet<>();
        JsonNode p1 = ok(o[0], o[1], get("/biz/store/snapshots/members").param("limit", "2"));
        assertEquals(2, p1.path("items").size());
        assertTrue(p1.path("syncToken").isMissingNode());
        p1.path("items").forEach(n -> assertTrue(seen.add(n.path("memberNo").asText())));
        JsonNode p2 = ok(o[0], o[1], get("/biz/store/snapshots/members").param("limit", "2")
                .param("cursor", p1.path("nextCursor").asText()));
        assertEquals(1, p2.path("items").size());
        assertTrue(p2.path("nextCursor").isMissingNode());
        assertFalse(p2.path("syncToken").asText().isBlank());
        p2.path("items").forEach(n -> assertTrue(seen.add(n.path("memberNo").asText())));
        assertEquals(3, seen.size());
    }

    @Test
    void since_returns_changes_and_tombstones_only() throws Exception {
        String[] o = owner("15965030061");
        String a = enroll(o, "15965030062", "A");
        String b = enroll(o, "15965030063", "B");
        enroll(o, "15965030064", "C");
        // 把三条挪到一分钟前，避开增量的 5 秒重叠窗
        jdbc.update("update mbr_member set updated_at = timestampadd(minute, -1, updated_at) where entity_no=?", o[2]);
        String token = ok(o[0], o[1], get("/biz/store/snapshots/members")).path("syncToken").asText();

        ok(o[0], o[1], body(put("/biz/members/" + a), "{\"remark\":\"A2\"}"));
        jdbc.update("update mbr_member set deleted=1, updated_at=now() where member_no=?", b);

        JsonNode inc = ok(o[0], o[1], get("/biz/store/snapshots/members").param("since", token));
        assertEquals(Set.of(a, b), texts(inc.path("items"), "memberNo"), inc.toString());
        inc.path("items").forEach(n -> assertEquals(b.equals(n.path("memberNo").asText()), n.path("deleted").asBoolean()));
    }

    @Test
    void tampered_cursor_is_bad_request() throws Exception {
        String[] o = owner("15965030071");
        for (String bad : List.of("not-base64!!", "djF8eHh4", "")) {
            JsonNode env = call(o[0], o[1], get("/biz/store/snapshots/members").param("cursor", bad));
            assertEquals(10400, env.path("code").asInt(), bad + " " + env);
        }
        assertEquals(10400, call(o[0], o[1], get("/biz/store/snapshots/members").param("since", "eHh4"))
                .path("code").asInt());
        assertEquals(10400, call(o[0], o[1], get("/biz/store/snapshots/members").param("limit", "501"))
                .path("code").asInt());
    }

    /** 名单里有明文手机号：开单与会员管理两个权限都有才给，只能开单的收银员下载不了。走真实登录与完整的权限检查 */
    @Test
    void member_snapshot_needs_order_create_and_customer() throws Exception {
        String[] o = owner("15965030091");
        String member = enroll(o, "15965030092", "王小姐");
        String sale = staffWith(o, "15965030093", "biz:order:create");
        String viewer = staffWith(o, "15965030094", "biz:customer");
        String both = staffWith(o, "15965030095", "biz:order:create", "biz:customer");
        for (String token : List.of(sale, viewer)) {
            JsonNode env = call(token, o[1], get("/biz/store/snapshots/members"));
            assertEquals(ErrorCode.BIZ_ROLE_FORBIDDEN.code(), env.path("code").asInt(), env.toString());
            assertFalse(env.toString().contains(member), "被拒时不带任何会员资料");
        }
        assertEquals(Set.of(member), texts(ok(both, o[1], get("/biz/store/snapshots/members")).path("items"), "memberNo"));
    }

    /** 只有这几个权限的店员，回登录后的令牌 */
    private String staffWith(String[] o, String phone, String... perms) throws Exception {
        String role = ok(o[0], o[1], body(post("/biz/roles"), "{\"name\":\"R" + phone + "\",\"perms\":"
                + json.writeValueAsString(perms) + "}")).path("roleCode").asText();
        String no = ok(o[0], o[1], body(post("/biz/staff"), "{\"loginPhone\":\"" + phone + "\"}"))
                .path("mchAccountNo").asText();
        ok(o[0], o[1], body(post("/biz/staff/" + no + "/store"),
                "{\"storeNo\":\"" + o[1] + "\",\"role\":\"" + role + "\"}"));
        String token = login(phone);
        Set<String> held = new HashSet<>();
        ok(token, o[1], get("/biz/context")).path("perms").forEach(p -> held.add(p.asText()));
        assertEquals(Set.of(perms), held);
        return token;
    }

    @Test
    void member_snapshot_has_plain_phone() throws Exception {
        String[] o = owner("15965030081");
        String m = enroll(o, "15965030082", "王小姐");
        JsonNode item = ok(o[0], o[1], get("/biz/store/snapshots/members")).path("items").get(0);
        assertEquals(m, item.path("memberNo").asText());
        assertEquals("15965030082", item.path("phone").asText());
        assertEquals("王小姐", item.path("name").asText());
        assertFalse(item.path("deleted").asBoolean());
        assertTrue(item.path("updatedAt").asText().endsWith("Z"));
    }

    @Test
    void goods_snapshots_split_services_and_products() throws Exception {
        String[] o = owner("15965030091");
        String market = jdbc.queryForObject("select coalesce(max(market),'CN') from prd_sku", String.class);
        insertGoods(o, "GSYNC1", "SKSYNC1", "SERVICE", "剪髮", 80000, market);
        insertGoods(o, "GSYNC2", "SKSYNC2", "NORMAL", "洗髮精", 45000, market);

        JsonNode services = ok(o[0], o[1], get("/biz/store/snapshots/beauty-services")).path("items");
        assertEquals(Set.of("SKSYNC1"), texts(services, "itemNo"));
        assertEquals(80000, services.get(0).path("priceMinor").asLong());
        JsonNode products = ok(o[0], o[1], get("/biz/store/snapshots/beauty-products")).path("items");
        assertEquals(Set.of("SKSYNC2"), texts(products, "skuNo"));
    }

    private void insertGoods(String[] o, String goodsNo, String skuNo, String type, String title, long price,
                             String market) {
        jdbc.update("insert into prd_goods(goods_no, entity_no, store_no, title, type, on_sale, audit_status,"
                + " created_at, updated_at) values (?,?,?,?,?,1,'APPROVED',now(),now())",
                goodsNo, o[2], o[1], title, type);
        jdbc.update("insert into prd_sku(sku_no, goods_no, entity_no, market, price, status, created_at, updated_at)"
                + " values (?,?,?,?,?,'ACTIVE',now(),now())", skuNo, goodsNo, o[2], market, price);
    }
}
