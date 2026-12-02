package ai.neargo.shop.commercebridge;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.merchant.chain.ChainDefaultService;
import java.util.LinkedHashMap;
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
 * n_base 四域 WP6（TDD-n_base四域落地 AC9 / AC10 / AC11）：门店分组与区域授权、跨集团加盟邀请、开通连锁版建默认连锁。
 * 走真 HTTP 链路（路由策略、鉴权、Bean Validation、服务、平台库）。
 */
@SpringBootTest(
        properties = {
            "shop.auth.token-store=db",
            "shop.management.signing-key=chain-operations-test-key-at-least-thirty-two-characters",
            "commerce.enabled=true",
            "commerce.access.active-key-id=test",
            "commerce.access.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "spring.autoconfigure.exclude=ai.neargo.commerce.starter.CommercePersistenceAutoConfiguration,"
                + "ai.neargo.commerce.starter.CommerceStoreRelinkAutoConfiguration,"
                + "ai.neargo.common.security.SecurityAutoConfiguration,ai.neargo.common.security.SessionStoreAutoConfiguration,"
                + "ai.neargo.common.data.DataAutoConfiguration",
            "spring.datasource.url=jdbc:h2:mem:chain_operations;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        })
@ActiveProfiles("test")
class ChainOperationsTest {

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class TestPersistence {
        @org.springframework.context.annotation.Bean
        ai.neargo.commerce.core.spi.CommerceUnitOfWork uow(
                javax.sql.DataSource ds,
                org.springframework.transaction.PlatformTransactionManager manager) {
            return new ai.neargo.commerce.persistence.JdbcCommerceUnitOfWork(ds, manager);
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired OtpStore otp;
    @Autowired ChainDefaultService chainDefaults;
    MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    // ------------------------------------------------------------------ AC10 门店分组 + 区域授权

    @Test
    void storeGroupsReplaceWholeSetAndRegionalGrantCoversMemberStores() throws Exception {
        String[] hq = newModelOwner("15977070101");
        String[] other = newModelOwner("15977070102");
        String m = space(hq, "group-hq");
        String chain = chain(hq, m, "分组连锁");
        join(hq, chain);

        // 成员须是连锁的生效成员；FLOAT 须带幅度、其他不能带
        assertEquals(70131, request(hq, "PUT", "/biz/chain/store-groups",
                List.of(group(null, "华东", List.of(other[1]), "UNIFIED", null)), "g-bad-member", hq[1]).path("code").asInt());
        assertEquals(70132, request(hq, "PUT", "/biz/chain/store-groups",
                List.of(group(null, "华东", List.of(hq[1]), "FLOAT", null)), "g-bad-rule", hq[1]).path("code").asInt());
        assertEquals(70132, request(hq, "PUT", "/biz/chain/store-groups",
                List.of(group(null, "华东", List.of(), "UNIFIED", null), group(null, "华东", List.of(), "UNIFIED", null)),
                "g-dup-name", hq[1]).path("code").asInt());

        var body = List.of(group(null, "华东", List.of(hq[1]), "FLOAT", -200));
        JsonNode saved = success(hq, "PUT", "/biz/chain/store-groups", body, "g-1", hq[1]);
        assertEquals(1, saved.size(), saved.toString());
        String groupNo = saved.path(0).path("groupNo").asText();
        assertEquals("FLOAT", saved.path(0).path("rule").asText());
        assertEquals(-200, saved.path(0).path("floatBp").asInt());
        assertEquals(hq[1], saved.path(0).path("storeNos").path(0).asText());
        // 同键同体重放首次结果，不再建一组
        assertEquals(groupNo, success(hq, "PUT", "/biz/chain/store-groups", body, "g-1", hq[1]).path(0).path("groupNo").asText());
        JsonNode listed = success(hq, "GET", "/biz/chain/store-groups", null, null, hq[1]);
        assertEquals(1, listed.size(), listed.toString());

        // 区域经理：另一个人只拿到这个分组上的 store.read，就能读组内门店
        String manager = actor(other);
        String storeContext = "/biz/stores/" + hq[1] + "/operating-context?managementNo=" + m;
        grant(hq, m, manager, "SPACE", m, "management.enter");
        assertNotEquals(0, request(other, "GET", storeContext, null, null, null).path("code").asInt());
        grant(hq, m, manager, "STORE_GROUP", groupNo, "store.read");
        assertEquals(hq[1], success(other, "GET", storeContext, null, null, null).path("storeNo").asText());
        JsonNode roles = success(hq, "GET", "/biz/chain/hq-roles", null, null, hq[1]);
        assertTrue(contains(roles, "STORE_GROUP", groupNo, manager), roles.toString());
        assertTrue(contains(roles, "CHAIN", chain, actor(hq)), roles.toString());

        // 改名并清空成员（保留分组号）→ 组上的授权不再覆盖这家店；再整组清空 → 分组删除
        JsonNode renamed = success(hq, "PUT", "/biz/chain/store-groups",
                List.of(group(groupNo, "华东一区", List.of(), "PROMOTION_ONLY", null)), "g-2", hq[1]);
        assertEquals(groupNo, renamed.path(0).path("groupNo").asText());
        assertEquals("华东一区", renamed.path(0).path("name").asText());
        assertNotEquals(0, request(other, "GET", storeContext, null, null, null).path("code").asInt());
        assertTrue(success(hq, "PUT", "/biz/chain/store-groups", List.of(), "g-3", hq[1]).isEmpty());
        assertEquals(0, jdbc.queryForObject("select count(*) from mch_store_group where chain_no=?", Integer.class, chain));
        // 没有连锁权限的人看不到分组
        assertEquals(70121, request(other, "GET", "/biz/chain/store-groups", null, null, null, chain).path("code").asInt());
    }

    // ------------------------------------------------------------------ AC9 加盟合约 + 跨集团入连锁

    @Test
    void franchiseInvitationJoinsChainAcrossGroupsOnlyWhenOwnerAccepts() throws Exception {
        String[] hq = newModelOwner("15977070201");
        String[] franchisee = newModelOwner("15977070202");
        String m = space(hq, "franchise-hq");
        String chain = chain(hq, m, "加盟连锁");
        String hqEntity = entityOf(hq[1]), franchiseeEntity = entityOf(franchisee[1]);

        // 同集团门店不走加盟（直接入连锁）；加盟主体须是门店主体
        assertEquals(70127, request(hq, "POST", "/biz/chain/franchise-invitations",
                invite(hq[1], hqEntity), "inv-same", null, chain).path("code").asInt());
        assertEquals(70127, request(hq, "POST", "/biz/chain/franchise-invitations",
                invite(franchisee[1], hqEntity), "inv-entity", null, chain).path("code").asInt());

        JsonNode invited = success(hq, "POST", "/biz/chain/franchise-invitations",
                invite(franchisee[1], franchiseeEntity), "inv-1", null, chain);
        String franchiseNo = invited.path("franchiseNo").asText();
        assertEquals("INVITED", invited.path("status").asText(), invited.toString());
        assertEquals(5, invited.path("billDay").asInt());
        assertEquals(100, invited.path("feeRule").path("monthlyFee").asInt(), invited.toString());
        assertNotEquals(m, invited.path("franchiseeManagementNo").asText());
        // 每店至多一份邀请中或生效的合约
        assertNotEquals(0, request(hq, "POST", "/biz/chain/franchise-invitations",
                invite(franchisee[1], franchiseeEntity), "inv-2", null, chain).path("code").asInt());

        JsonNode patched = success(hq, "PATCH", "/biz/chain/franchise",
                Map.of("storeNo", franchisee[1], "perm", "storeKeepLocalPrice", "on", true, "billDay", 8), null, null, chain);
        assertTrue(patched.path("permissions").path("storeKeepLocalPrice").asBoolean(), patched.toString());
        assertTrue(patched.path("permissions").path("hqViewMemberDetail").asBoolean(), patched.toString());
        assertEquals(8, success(hq, "GET", "/biz/chain/franchise?storeNo=" + franchisee[1], null, null, null, chain)
                .path("billDay").asInt());

        // 总部在接受前读不到加盟店
        String franchiseStore = "/biz/stores/" + franchisee[1] + "/operating-context?managementNo=" + m;
        assertNotEquals(0, request(hq, "GET", franchiseStore, null, null, null).path("code").asInt());
        // 只有门店所在集团的所有人能接受
        assertEquals(70129, request(hq, "POST", "/biz/store/chain-invitations/accept",
                Map.of("franchiseNo", franchiseNo), "acc-hq", franchisee[1]).path("code").asInt());
        // 新模型门店没有连锁权益：与入连锁预检同一准入
        assertEquals(70102, request(franchisee, "POST", "/biz/store/chain-invitations/accept",
                Map.of("franchiseNo", franchiseNo), "acc-0", franchisee[1]).path("code").asInt());
        entitleChain(franchisee[1]);
        JsonNode accepted = success(franchisee, "POST", "/biz/store/chain-invitations/accept",
                Map.of("franchiseNo", franchiseNo), "acc-1", franchisee[1]);
        assertEquals("ACTIVE", accepted.path("status").asText(), accepted.toString());
        assertFalse(accepted.path("bindingNo").asText().isBlank(), accepted.toString());
        assertFalse(accepted.path("grantNo").asText().isBlank(), accepted.toString());
        // 同单：成员 + 授权 + 合约
        JsonNode members = success(hq, "GET", "/biz/chain/stores", null, null, null, chain);
        assertEquals(1, members.size(), members.toString());
        assertEquals(franchisee[1], members.path(0).path("storeNo").asText());
        assertEquals("FRANCHISE", members.path(0).path("ownership").asText(), members.toString());
        assertEquals(1, jdbc.queryForObject("select count(*) from mch_grant where grant_no=? and management_no=? and actor_no=?"
                + " and resource_type='STORE' and resource_no=? and status='ACTIVE'", Integer.class,
                accepted.path("grantNo").asText(), m, actor(hq), franchisee[1]));
        assertEquals(franchisee[1], success(hq, "GET", franchiseStore, null, null, null).path("storeNo").asText());
        // 重放首次结果；已生效的邀请不能再拒绝
        assertEquals(accepted.path("bindingNo").asText(), success(franchisee, "POST", "/biz/store/chain-invitations/accept",
                Map.of("franchiseNo", franchiseNo), "acc-1", franchisee[1]).path("bindingNo").asText());
        assertEquals(70128, request(franchisee, "POST", "/biz/store/chain-invitations/decline",
                Map.of("franchiseNo", franchiseNo), "dec-1", franchisee[1]).path("code").asInt());
        // 已在连锁里的门店不能再受邀
        assertNotEquals(0, request(hq, "POST", "/biz/chain/franchise-invitations",
                invite(franchisee[1], franchiseeEntity), "inv-3", null, chain).path("code").asInt());
    }

    @Test
    void franchiseeCanDeclineAndDeclinedInvitationCannotBeAccepted() throws Exception {
        String[] hq = newModelOwner("15977070301");
        String[] franchisee = newModelOwner("15977070302");
        String m = space(hq, "decline-hq");
        String chain = chain(hq, m, "拒绝连锁");
        String franchiseNo = success(hq, "POST", "/biz/chain/franchise-invitations",
                invite(franchisee[1], entityOf(franchisee[1])), "inv-d", null, chain).path("franchiseNo").asText();
        JsonNode declined = success(franchisee, "POST", "/biz/store/chain-invitations/decline",
                Map.of("franchiseNo", franchiseNo), "dec-d", franchisee[1]);
        assertEquals("DECLINED", declined.path("status").asText(), declined.toString());
        entitleChain(franchisee[1]);
        assertEquals(70128, request(franchisee, "POST", "/biz/store/chain-invitations/accept",
                Map.of("franchiseNo", franchiseNo), "acc-d", franchisee[1]).path("code").asInt());
        assertEquals(0, jdbc.queryForObject("select count(*) from mch_chain_store where store_no=? and status='ACTIVE'",
                Integer.class, franchisee[1]));
        // 拒绝后可以重新邀请
        assertEquals("INVITED", success(hq, "POST", "/biz/chain/franchise-invitations",
                invite(franchisee[1], entityOf(franchisee[1])), "inv-d2", null, chain).path("status").asText());
    }

    // ------------------------------------------------------------------ AC11 开通连锁版 → 默认品牌 + 连锁

    @Test
    void openingChainPlanCreatesDefaultBrandAndChainOnce() throws Exception {
        String[] owner = newModelOwner("15977070401");
        String entity = entityOf(owner[1]);
        entitleChain(owner[1]);
        String chain = chainDefaults.ensureDefault(entity);
        var row = jdbc.queryForMap("select management_no, brand_no, entity_no, status from mch_chain where chain_no=?", chain);
        assertEquals(entity, row.get("entity_no"));
        assertEquals("ACTIVE", row.get("status"));
        String m = (String) row.get("management_no");
        assertEquals(m, jdbc.queryForObject("select management_no from mch_entity where entity_no=?", String.class, entity));
        assertEquals(jdbc.queryForObject("select name from mch_group where management_no=?", String.class, m),
                jdbc.queryForObject("select name from mch_brand where brand_no=?", String.class, row.get("brand_no")));
        assertEquals(1, jdbc.queryForObject("select count(*) from mch_settlement_designation where subject_type='CHAIN'"
                + " and subject_no=? and status='ACTIVE'", Integer.class, chain));
        // 开通主体的门店作为直营成员加入
        assertEquals(chain, jdbc.queryForObject("select chain_no from mch_chain_store where store_no=? and status='ACTIVE'",
                String.class, owner[1]));
        JsonNode members = success(owner, "GET", "/biz/chain/stores", null, null, owner[1]);
        assertEquals("DIRECT", members.path(0).path("ownership").asText(), members.toString());
        // 可重复执行：集团已有连锁就不再建
        assertEquals(chain, chainDefaults.ensureDefault(entity));
        assertEquals(1, jdbc.queryForObject("select count(*) from mch_chain where management_no=?", Integer.class, m));
        assertEquals(1, jdbc.queryForObject("select count(*) from mch_brand where management_no=?", Integer.class, m));
    }

    // ------------------------------------------------------------------ 夹具

    private static Map<String, Object> group(String no, String name, List<String> stores, String rule, Integer floatBp) {
        var g = new LinkedHashMap<String, Object>();
        if (no != null) g.put("groupNo", no);
        g.put("name", name);
        g.put("storeNos", stores);
        g.put("rule", rule);
        if (floatBp != null) g.put("floatBp", floatBp);
        return g;
    }

    private static Map<String, Object> invite(String store, String entity) {
        return Map.of("storeNo", store, "franchiseeEntityNo", entity, "feeRule", Map.of("monthlyFee", 100, "revenueShareBp", 300),
                "billDay", 5, "permissions", Map.of("hqViewMemberDetail", true));
    }

    private static boolean contains(JsonNode roles, String type, String no, String actor) {
        for (JsonNode r : roles)
            if (type.equals(r.path("resourceType").asText()) && no.equals(r.path("resourceNo").asText())
                    && actor.equals(r.path("actorNo").asText())) return true;
        return false;
    }

    private String entityOf(String store) {
        return jdbc.queryForObject("select entity_no from mch_store where store_no=?", String.class, store);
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

    /** 新店主：登录 → 快速开店 → 门店改成新模型 → 重新登录 */
    private String[] newModelOwner(String phone) throws Exception {
        String first = login(phone);
        JsonNode profile = json.readTree(mvc.perform(post("/biz/merchant/quick-start")
                        .header("Authorization", "Bearer " + first).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeName\":\"Chain ops shop " + phone + "\"}"))
                .andReturn().getResponse().getContentAsString()).path("data");
        String store = profile.path("currentStoreNo").asText();
        assertFalse(store.isBlank(), profile.toString());
        jdbc.update("update mch_store set commerce_model='STORE_V1', business_type_code='RETAIL' where store_no=?", store);
        return new String[] {login(phone), store};
    }

    private JsonNode request(String[] who, String method, String path, Object body, String key, String store) throws Exception {
        return request(who, method, path, body, key, store, null);
    }

    private JsonNode request(String[] who, String method, String path, Object body, String key, String store, String chain)
            throws Exception {
        MockHttpServletRequestBuilder r = switch (method) {
            case "POST" -> post(path);
            case "PUT" -> put(path);
            case "PATCH" -> patch(path);
            default -> get(path);
        };
        r.header("Authorization", "Bearer " + who[0]);
        if (store != null) r.header("X-Store-No", store);
        if (chain != null) r.header("X-Chain-No", chain);
        if (body != null) r.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (key != null) r.header("Idempotency-Key", key);
        String response = mvc.perform(r).andReturn().getResponse().getContentAsString();
        JsonNode result = json.readTree(response);
        assertTrue(result.has("code"), method + " " + path + " → " + response);
        return result;
    }

    private JsonNode success(String[] who, String method, String path, Object body, String key, String store) throws Exception {
        return success(who, method, path, body, key, store, null);
    }

    private JsonNode success(String[] who, String method, String path, Object body, String key, String store, String chain)
            throws Exception {
        JsonNode result = request(who, method, path, body, key, store, chain);
        assertEquals(0, result.path("code").asInt(), method + " " + path + " → " + result);
        return result.path("data");
    }

    private String actor(String[] who) throws Exception {
        return success(who, "GET", "/biz/management/context", null, null, null).path("actorKey").asText();
    }

    private String space(String[] owner, String name) throws Exception {
        JsonNode sources = success(owner, "GET", "/biz/management/context", null, null, null);
        String account = sources.path("bootstrapSources").path(0).path("accountNo").asText();
        return success(owner, "POST", "/biz/management/spaces", Map.of("name", name, "sourceAccountNo", account), name, null)
                .path("managementNo").asText();
    }

    /** 品牌 + 连锁，以总部门店自己的主体收款 */
    private String chain(String[] owner, String m, String name) throws Exception {
        String entity = entityOf(owner[1]);
        jdbc.update("UPDATE mch_entity SET status='ACTIVE',ownership_change_no=NULL WHERE entity_no=?", entity);
        String brand = success(owner, "POST", "/biz/brands", Map.of("managementNo", m, "name", name + "品牌", "status", "ACTIVE"),
                name + "-brand", null).path("brandNo").asText();
        return success(owner, "POST", "/biz/chains", Map.of("managementNo", m, "name", name, "brandNo", brand, "entityNo", entity),
                name + "-chain", null).path("chainNo").asText();
    }

    /** 总部自己的门店直营入连锁（门店侧入退连锁那条路） */
    private void join(String[] owner, String chain) throws Exception {
        String m = success(owner, "GET", "/biz/chain", null, null, null, chain).path("managementNo").asText();
        String actor = actor(owner);
        for (String permission : List.of("store.read", "store.brand.change")) grant(owner, m, actor, "STORE", owner[1], permission);
        entitleChain(owner[1]);
        JsonNode check = success(owner, "POST", "/biz/store/chain-changes/check", Map.of("action", "JOIN", "chainNo", chain), null, owner[1]);
        var command = new LinkedHashMap<String, Object>();
        command.put("action", "JOIN");
        command.put("chainNo", chain);
        command.put("checkToken", check.path("checkToken").asText());
        command.put("expectedStoreRevision", check.path("storeVersion").asLong());
        command.put("expectedScopeRevision", check.path("bindingRevision").asLong());
        command.put("expectedToChainRevision", check.path("toRevision").asLong());
        assertTrue(success(owner, "POST", "/biz/store/chain-changes", command, "join-" + owner[1], owner[1]).path("applied").asBoolean());
    }

    private void grant(String[] owner, String m, String actor, String type, String no, String permission) throws Exception {
        success(owner, "POST", "/biz/management/spaces/" + m + "/grants",
                Map.of("actorNo", actor, "resourceType", type, "resourceNo", no, "permissionCode", permission), null, null);
    }

    private void entitleChain(String store) {
        jdbc.update("INSERT INTO mch_store_end_grant(tenant_no,grant_no,store_no,end_code,entitlement_code,start_at,end_at,state)"
                + " VALUES('MAIN',?,?,'CHAIN','END_CHAIN',?,NULL,'ACTIVE')", "EG" + store, store, System.currentTimeMillis() - 60_000);
    }
}
