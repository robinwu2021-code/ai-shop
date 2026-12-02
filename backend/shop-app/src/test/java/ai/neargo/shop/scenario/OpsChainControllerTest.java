package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.support.TestLogin;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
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
 * AC14（TDD-n_base四域落地 WP7）：运营端只读看连锁、品牌与成员门店，门店列表按连锁筛并带连锁归属。
 *
 * <p>数据：集团甲的主体 A 开店 SA，另一集团的主体 B 开店 SB；甲集团建品牌、连锁（连锁主体 = A），SA、SB 都入连锁。
 * 于是 SA 直营不清分、SB 加盟要清分 —— 两个值都由 {@code StoreChainPort.Chain} 判，接口只是转述。
 */
@SpringBootTest
@ActiveProfiles("test")
class OpsChainControllerTest {

    @Autowired
    private ai.neargo.shop.common.OtpStore otpStore;
    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcTemplate jdbc;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    /** 快速开店，返回门店号 */
    private String shop(String phone, String name) throws Exception {
        String token = TestLogin.merchantOwner(mvc(), json, otpStore, phone);
        String body = mvc().perform(post("/biz/merchant/quick-start").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"storeName\":\"" + name + "\"}"))
                .andReturn().getResponse().getContentAsString();
        String store = json.readTree(body).path("data").path("currentStoreNo").asString();
        assertThat(store).as(body).isNotBlank();
        return store;
    }

    private String entityOf(String store) {
        return jdbc.queryForObject("SELECT entity_no FROM mch_store WHERE store_no=?", String.class, store);
    }

    private JsonNode ok(String ops, MockHttpServletRequestBuilder r) throws Exception {
        String body = mvc().perform(r.header("Authorization", "Bearer " + ops)).andReturn().getResponse().getContentAsString();
        JsonNode env = json.readTree(body);
        assertThat(env.path("code").asInt()).as(body).isZero();
        return env.path("data");
    }

    private record Fixture(String chain, String brand, String management, String storeA, String storeB, String entityA) {
    }

    private Fixture seed(String suffix, String phoneA, String phoneB) throws Exception {
        String storeA = shop(phoneA, "连锁直营店" + suffix);
        String storeB = shop(phoneB, "连锁加盟店" + suffix);
        String entityA = entityOf(storeA);
        String entityB = entityOf(storeB);
        String management = "MGT" + suffix;
        String brand = "BRT" + suffix;
        String chain = "CHT" + suffix;
        jdbc.update("UPDATE mch_entity SET management_no=? WHERE entity_no=?", management, entityA);
        jdbc.update("UPDATE mch_entity SET management_no=? WHERE entity_no=?", "MGO" + suffix, entityB);
        jdbc.update("INSERT INTO mch_group(tenant_no,management_no,name,owner_actor_no,status,bootstrap_source_account_no)"
                + " VALUES('MAIN',?,?,'MCH:T','ACTIVE','T')", management, "测试集团" + suffix);
        jdbc.update("INSERT INTO mch_brand(tenant_no,brand_no,management_no,legal_entity_no,name,name_key,status,stored_value_status,scope_revision)"
                + " VALUES('MAIN',?,?,?,?,?,'ACTIVE','NONE',0)", brand, management, entityA, "测试品牌" + suffix, "测试品牌" + suffix);
        jdbc.update("INSERT INTO mch_chain(tenant_no,chain_no,management_no,brand_no,entity_no,name,name_key,status,stored_value_status,scope_revision)"
                + " VALUES('MAIN',?,?,?,?,?,?,'ACTIVE','NONE',0)", chain, management, brand, entityA, "测试连锁" + suffix, "测试连锁" + suffix);
        Timestamp now = Timestamp.from(Instant.now());
        for (String store : new String[] {storeA, storeB}) {
            jdbc.update("INSERT INTO mch_chain_store(tenant_no,binding_no,chain_no,brand_no,store_no,status,effective_from,scope_revision,change_no,active_store_no)"
                    + " VALUES('MAIN',?,?,?,?,'ACTIVE',?,0,?,?)", "BD" + store, chain, brand, store, now, "CG" + store, store);
        }
        jdbc.update("INSERT INTO mch_settlement_designation(tenant_no,designation_no,subject_type,subject_no,entity_no,version_index,status,effective_at)"
                + " VALUES('MAIN',?,'CHAIN',?,?,1,'ACTIVE',?)", "SD" + suffix, chain, entityA, now);
        return new Fixture(chain, brand, management, storeA, storeB, entityA);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
    }

    @Test
    @DisplayName("★ AC14 连锁列表与筛选 · 详情带结算指定 · 成员带直营 / 加盟与是否清分")
    void chainsDetailAndMembers() throws Exception {
        String sfx = suffix();
        Fixture f = seed(sfx, "16610140001", "16610140002");
        String ops = TestLogin.admin(mvc(), json);

        JsonNode page = ok(ops, get("/ops/chains").param("keyword", "测试连锁" + sfx));
        assertThat(page.path("total").asLong()).isEqualTo(1);
        JsonNode row = page.path("records").path(0);
        assertThat(row.path("chainNo").asString()).isEqualTo(f.chain());
        assertThat(row.path("managementNo").asString()).isEqualTo(f.management());
        assertThat(row.path("managementName").asString()).isEqualTo("测试集团" + sfx);
        assertThat(row.path("brand").path("brandNo").asString()).isEqualTo(f.brand());
        assertThat(row.path("brand").path("name").asString()).isEqualTo("测试品牌" + sfx);
        assertThat(row.path("chainEntity").path("entityNo").asString()).isEqualTo(f.entityA());
        assertThat(row.path("status").asString()).isEqualTo("ACTIVE");
        assertThat(row.path("storedValueStatus").asString()).isEqualTo("NONE");
        assertThat(row.path("storeCount").asLong()).isEqualTo(2);

        // 每个筛选都要真的筛：对的值命中，错的值落空
        assertThat(ok(ops, get("/ops/chains").param("managementNo", f.management())).path("total").asLong()).isEqualTo(1);
        assertThat(ok(ops, get("/ops/chains").param("brandNo", f.brand())).path("total").asLong()).isEqualTo(1);
        assertThat(ok(ops, get("/ops/chains").param("brandNo", f.brand()).param("status", "INACTIVE")).path("total").asLong()).isZero();
        assertThat(ok(ops, get("/ops/chains").param("managementNo", "NOPE" + sfx)).path("total").asLong()).isZero();

        JsonNode detail = ok(ops, get("/ops/chain").param("chainNo", f.chain()));
        assertThat(detail.path("chainNo").asString()).isEqualTo(f.chain());
        assertThat(detail.path("storeCount").asLong()).isEqualTo(2);
        assertThat(detail.path("settlement").path("designationNo").asString()).isEqualTo("SD" + sfx);
        assertThat(detail.path("settlement").path("entityNo").asString()).isEqualTo(f.entityA());
        assertThat(detail.path("settlement").path("status").asString()).isEqualTo("ACTIVE");

        JsonNode members = ok(ops, get("/ops/chain/stores").param("chainNo", f.chain()));
        assertThat(members).hasSize(2);
        JsonNode a = member(members, f.storeA());
        assertThat(a.path("ownership").asString()).isEqualTo("DIRECT");
        assertThat(a.path("clearingRequired").asBoolean()).isFalse();
        assertThat(a.path("entityNo").asString()).isEqualTo(f.entityA());
        assertThat(a.path("state").path("lifecycle").asString()).isNotBlank();
        assertThat(a.path("joinedAt").isNumber()).isTrue();
        JsonNode b = member(members, f.storeB());
        assertThat(b.path("ownership").asString()).isEqualTo("FRANCHISE");
        assertThat(b.path("clearingRequired").asBoolean()).isTrue();

        // 不存在的连锁：业务码非 0，不是 500
        String miss = mvc().perform(get("/ops/chain").param("chainNo", "CH_NOPE" + sfx).header("Authorization", "Bearer " + ops))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(miss).path("code").asInt()).isNotZero();
    }

    @Test
    @DisplayName("★ AC14 品牌列表带商标主体与连锁数 · 门店列表按连锁筛并带 chain 块")
    void brandsAndStoresByChain() throws Exception {
        String sfx = suffix();
        Fixture f = seed(sfx, "16610140003", "16610140004");
        String ops = TestLogin.admin(mvc(), json);

        JsonNode brands = ok(ops, get("/ops/brands").param("managementNo", f.management()));
        assertThat(brands.path("total").asLong()).isEqualTo(1);
        JsonNode brand = brands.path("records").path(0);
        assertThat(brand.path("brandNo").asString()).isEqualTo(f.brand());
        assertThat(brand.path("trademarkHolderEntityNo").asString()).isEqualTo(f.entityA());
        assertThat(brand.path("status").asString()).isEqualTo("ACTIVE");
        assertThat(brand.path("chainCount").asLong()).isEqualTo(1);
        assertThat(ok(ops, get("/ops/brands").param("keyword", "测试品牌" + sfx)).path("total").asLong()).isEqualTo(1);

        JsonNode stores = ok(ops, get("/ops/stores").param("chainNo", f.chain()));
        assertThat(stores.path("total").asLong()).isEqualTo(2);
        for (JsonNode s : stores.path("records")) {
            assertThat(s.path("chain").path("chainNo").asString()).isEqualTo(f.chain());
            assertThat(s.path("chain").path("name").asString()).isEqualTo("测试连锁" + sfx);
            String expected = s.path("storeNo").asString().equals(f.storeA()) ? "DIRECT" : "FRANCHISE";
            assertThat(s.path("chain").path("ownership").asString()).isEqualTo(expected);
        }
        // 不在任何连锁的筛选值：空页，不是全量
        assertThat(ok(ops, get("/ops/stores").param("chainNo", "CH_NOPE" + sfx)).path("total").asLong()).isZero();

        JsonNode detail = ok(ops, get("/ops/store").param("storeNo", f.storeB()));
        assertThat(detail.path("store").path("chain").path("ownership").asString()).isEqualTo("FRANCHISE");

        // 退出连锁后门店的 chain 为 null（不在连锁的门店没有品牌）
        jdbc.update("UPDATE mch_chain_store SET status='ENDED',active_store_no=NULL WHERE store_no=?", f.storeB());
        JsonNode after = ok(ops, get("/ops/store").param("storeNo", f.storeB()));
        assertThat(after.path("store").path("chain").isNull()).isTrue();
    }

    @Test
    @DisplayName("B 端预置角色清单：带权限码与可授的码表，OWNER 不在可改之列")
    void builtinBizRoles() throws Exception {
        String ops = TestLogin.admin(mvc(), json);
        JsonNode data = ok(ops, get("/ops/biz-roles"));
        assertThat(data.path("roles").isArray()).isTrue();
        assertThat(data.path("roles")).isNotEmpty();
        for (JsonNode r : data.path("roles")) {
            assertThat(r.path("builtin").asBoolean()).isTrue();
            assertThat(r.path("roleCode").asString()).isNotEqualTo("OWNER");
            assertThat(r.path("perms").isArray()).isTrue();
        }
        assertThat(data.path("points")).isNotEmpty();
        assertThat(data.path("points").path(0).path("code").asString()).isNotBlank();
        assertThat(data.path("points").path(0).path("label").asString()).isNotBlank();
    }

    private static JsonNode member(JsonNode rows, String store) {
        for (JsonNode r : rows) {
            if (store.equals(r.path("storeNo").asString())) {
                return r;
            }
        }
        throw new AssertionError("成员里没有 " + store + "：" + rows);
    }
}
