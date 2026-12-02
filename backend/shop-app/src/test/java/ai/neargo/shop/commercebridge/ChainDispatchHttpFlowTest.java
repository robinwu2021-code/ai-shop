package ai.neargo.shop.commercebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.OtpStore;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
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
 * AC12 端到端（TDD-n_base四域落地 WP5 连锁部分）：新模型门店的店主在 pocket 上走一遍门店侧与总部侧。
 *
 * <p>测的是路由登记（商城路由策略对未登记路由默认拒绝）、判权注解、请求体校验、作用域头，以及他店数字真的经交易 / 商品端口取到；
 * 下发规则本身见 shop-merchant 的 {@code ChainDispatchServiceTest}、{@code ChainPeerServiceTest}。
 */
@SpringBootTest(
        properties = {
            "shop.auth.token-store=db",
            "shop.management.signing-key=chain-admission-test-key-at-least-thirty-two-characters",
            "commerce.enabled=true",
            "commerce.access.active-key-id=test",
            "commerce.access.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "spring.autoconfigure.exclude=ai.neargo.commerce.starter.CommercePersistenceAutoConfiguration,"
                + "ai.neargo.commerce.starter.CommerceStoreRelinkAutoConfiguration,"
                + "ai.neargo.common.security.SecurityAutoConfiguration,ai.neargo.common.security.SessionStoreAutoConfiguration,"
                + "ai.neargo.common.data.DataAutoConfiguration",
            "spring.datasource.url=jdbc:h2:mem:chain_dispatch;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        })
@ActiveProfiles("test")
class ChainDispatchHttpFlowTest {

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
    MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private String login(String phone) throws Exception {
        mvc.perform(post("/biz/auth/otp/send").contentType(MediaType.APPLICATION_JSON).content("{\"phone\":\"" + phone + "\"}"));
        var body = mvc.perform(post("/biz/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"grantType\":\"PHONE_OTP\",\"principal\":\"" + phone + "\",\"agreed\":true,"
                                + "\"credential\":\"" + otp.peek(phone).orElseThrow() + "\"}"))
                .andReturn().getResponse().getContentAsString();
        JsonNode env = json.readTree(body);
        assertEquals(0, env.path("code").asInt(), body);
        return env.path("data").path("token").asText();
    }

    /** 新模型店主：快速开店 → 门店改成新模型 → 重新登录 */
    private String[] owner(String phone) throws Exception {
        String first = login(phone);
        String store = json.readTree(mvc.perform(post("/biz/merchant/quick-start").header("Authorization", "Bearer " + first)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"storeName\":\"Chain dispatch shop\"}"))
                .andReturn().getResponse().getContentAsString()).path("data").path("currentStoreNo").asText();
        assertFalse(store.isBlank());
        jdbc.update("update mch_store set commerce_model='STORE_V1', business_type_code='RETAIL' where store_no=?", store);
        return new String[] {login(phone), store};
    }

    private JsonNode request(String[] who, String method, String path, Object body, String key) throws Exception {
        MockHttpServletRequestBuilder r = "POST".equals(method) ? post(path) : get(path);
        r.header("Authorization", "Bearer " + who[0]);
        if (who[1] != null) r.header("X-Store-No", who[1]);
        if (body != null) r.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (key != null) r.header("Idempotency-Key", key);
        String response = mvc.perform(r).andReturn().getResponse().getContentAsString();
        JsonNode result = json.readTree(response);
        assertTrue(result.has("code"), method + " " + path + " → " + response);
        return result;
    }

    private JsonNode ok(String[] who, String method, String path, Object body, String key) throws Exception {
        JsonNode result = request(who, method, path, body, key);
        assertEquals(0, result.path("code").asInt(), method + " " + path + " → " + result);
        return result.path("data");
    }

    /** 建集团、品牌、连锁（店主的主体做连锁主体），门店直接写成成员（入连锁的检查见 ChainManagementAdmissionFlowTest） */
    private String chain(String[] owner) throws Exception {
        String[] account0 = {owner[0], null};
        JsonNode sources = ok(account0, "GET", "/biz/management/context", null, null);
        String account = sources.path("bootstrapSources").path(0).path("accountNo").asText();
        String management = ok(account0, "POST", "/biz/management/spaces", Map.of("name", "下发集团", "sourceAccountNo", account), "space")
                .path("managementNo").asText();
        String brand = ok(account0, "POST", "/biz/brands", Map.of("managementNo", management, "name", "下发品牌", "status", "ACTIVE"), "brand")
                .path("brandNo").asText();
        String entity = jdbc.queryForObject("select entity_no from mch_store where store_no=?", String.class, owner[1]);
        jdbc.update("UPDATE mch_entity SET status='ACTIVE',ownership_change_no=NULL WHERE entity_no=?", entity);
        String chain = ok(account0, "POST", "/biz/chains", Map.of("managementNo", management, "name", "下发连锁", "brandNo", brand, "entityNo", entity),
                "chain").path("chainNo").asText();
        jdbc.update("INSERT INTO mch_chain_store(tenant_no,binding_no,chain_no,store_no,status,effective_from,scope_revision,change_no,active_store_no)"
                + " VALUES('MAIN',?,?,?,'ACTIVE',?,0,?,?)", "BD" + owner[1], chain, owner[1], Timestamp.from(Instant.now()), "CD" + owner[1], owner[1]);
        return chain;
    }

    @Test
    void ownerDispatchesAppliesAndSeesProgress() throws Exception {
        String[] owner = owner("15965020311");
        String chain = chain(owner);

        JsonNode overview = ok(owner, "GET", "/biz/chain/overview", null, null);
        assertEquals(chain, overview.path("chain").path("chainNo").asText(), overview.toString());
        assertEquals("DIRECT", overview.path("chain").path("ownership").asText(), overview.toString());
        // 他店概况的数字经交易、商品端口取（这里看的是本店自己：直营互看，今日 0 单）
        JsonNode peer = ok(owner, "GET", "/biz/chain/peer?storeNo=" + owner[1], null, null);
        assertEquals(0, peer.path("todaySales").asLong(), peer.toString());
        assertTrue(peer.has("lowStockCount"), peer.toString());
        assertTrue(ok(owner, "POST", "/biz/chain/peer-stock", Map.of("storeNo", owner[1], "codes", List.of("NO-SUCH-SKU")), null).isEmpty());

        var body = Map.of("kind", "PRICE", "payload", Map.of("items", List.of(Map.of("skuNo", "K1", "price", 1200))),
                "scope", "ALL", "keepLocalPrice", true, "title", "春季调价");
        assertEquals(1, ok(owner, "POST", "/biz/chain/dispatches/preview", body, null).path("total").asInt());
        String no = ok(owner, "POST", "/biz/chain/dispatches", body, "dispatch-1").path("dispatchNo").asText();
        assertFalse(no.isBlank());
        assertEquals(no, ok(owner, "GET", "/biz/chain/dispatches", null, null).path(0).path("dispatchNo").asText());

        JsonNode mine = ok(owner, "GET", "/biz/chain/store-dispatches", null, null);
        assertEquals("PENDING", mine.path(0).path("status").asText(), mine.toString());
        assertEquals("PRICE", ok(owner, "GET", "/biz/chain/store-dispatch?dispatchNo=" + no, null, null).path("kind").asText());
        JsonNode applied = ok(owner, "POST", "/biz/chain/store-dispatches/apply", Map.of("dispatchNo", no, "keep", List.of("K1")), "apply-1");
        assertEquals("APPLIED", applied.path("status").asText(), applied.toString());

        JsonNode progress = ok(owner, "GET", "/biz/chain/dispatch-progress?dispatchNo=" + no, null, null);
        assertEquals(1, progress.path("applied").asInt(), progress.toString());
        assertEquals(0, ok(owner, "POST", "/biz/chain/dispatches/nudge", Map.of("dispatchNo", no), null).path("nudged").asInt());
        assertEquals("WITHDRAWN", ok(owner, "POST", "/biz/chain/dispatches/withdraw", Map.of("dispatchNo", no), null).path("status").asText());
    }

    @Test
    void unknownGroupAndBadBodiesAreRejected() throws Exception {
        String[] owner = owner("15965020312");
        chain(owner);
        var groups = Map.of("kind", "PRICE", "payload", Map.of(), "scope", "GROUPS", "groupNos", List.of("G1"));
        assertEquals(10404, request(owner, "POST", "/biz/chain/dispatches", groups, "groups").path("code").asInt()); // 本连锁没有分组 G1
        var badKind = Map.of("kind", "NOPE", "payload", Map.of(), "scope", "ALL");
        assertFalse(request(owner, "POST", "/biz/chain/dispatches", badKind, "bad").path("code").asInt() == 0);
        assertEquals(70126, request(owner, "GET", "/biz/chain/peer?storeNo=NOT-IN-CHAIN", null, null).path("code").asInt());
    }
}
