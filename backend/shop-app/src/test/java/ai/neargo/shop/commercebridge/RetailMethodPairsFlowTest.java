package ai.neargo.shop.commercebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import ai.neargo.commerce.api.foundation.FoundationQueryFacade;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.gateway.biz.NoIdPathAliasFilter;
import ai.neargo.shop.invbridge.OfflineSaleRemote;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.method.HandlerMethod;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 零售商户端「方法合规」的新旧写法在真实链路上结果相同（TDD-零售接口方法合规 AC4–AC6）。
 *
 * <p>与 {@code NoIdPathAliasFlowTest} 同一套装法：新模型门店的店主，别名过滤器排在安全链前面。
 */
@SpringBootTest(
        properties = {
            "shop.auth.token-store=db",
            "shop.pos-pin.pepper=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "shop.sms.stub=true",
            "shop.inventory.service.base-url=http://127.0.0.1:9",
            "shop.inventory.service.app-key=test-key",
            "shop.inventory.service.app-secret=test-secret",
            "commerce.enabled=true",
            "commerce.access.active-key-id=test",
            "commerce.access.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "spring.autoconfigure.exclude=ai.neargo.common.security.SecurityAutoConfiguration,ai.neargo.common.security.SessionStoreAutoConfiguration,"
                + "ai.neargo.common.data.DataAutoConfiguration"
        })
@ActiveProfiles("test")
class RetailMethodPairsFlowTest {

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
    @Autowired NoIdPathAliasFilter aliases;
    @MockitoBean FoundationQueryFacade foundation;
    @MockitoBean OfflineSaleRemote offlineSales;
    MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(aliases).apply(springSecurity()).build();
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

    /** 新模型（STORE_V1）门店的店主：准入按路由登记表放行，没登记的路径一律拒绝。回 {token, storeNo} */
    private String[] newModelOwner(String phone) throws Exception {
        String first = login(phone);
        JsonNode profile = json.readTree(mvc.perform(post("/biz/merchant/quick-start")
                        .header("Authorization", "Bearer " + first).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeName\":\"Method shop\"}"))
                .andReturn().getResponse().getContentAsString()).path("data");
        String store = profile.path("currentStoreNo").asText();
        assertFalse(store.isBlank(), profile.toString());
        jdbc.update("update mch_store set commerce_model='STORE_V1', business_type_code='RETAIL' where store_no=?",
                store);
        return new String[] {login(phone), store};
    }

    private static MockHttpServletRequestBuilder as(String[] owner, MockHttpServletRequestBuilder req) {
        return req.header("Authorization", "Bearer " + owner[0]).header("X-Store-No", owner[1]);
    }

    private JsonNode ok(String[] owner, MockHttpServletRequestBuilder req) throws Exception {
        var resp = mvc.perform(as(owner, req)).andReturn().getResponse();
        JsonNode env = json.readTree(resp.getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(env.path("code").isInt(), "HTTP " + resp.getStatus() + "：" + resp.getContentAsString());
        assertEquals(0, env.path("code").asInt(-1), env.toString());
        return env.path("data");
    }

    private static MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder req, String content) {
        return req.contentType(MediaType.APPLICATION_JSON).content(content);
    }

    /** 按对照表的一个写法造请求：GET、DELETE 的参数放查询串，其余放 JSON 请求体。 */
    private MockHttpServletRequestBuilder form(String verb, String address, String sample) throws Exception {
        String[] parts = address.split("\\?", 2);
        var req = request(HttpMethod.valueOf(verb), java.net.URI.create(parts[0]));
        if (parts.length > 1) req.param("model", "unified");
        if (verb.equals("GET") || verb.equals("DELETE")) {
            for (var field : json.readTree(sample).properties()) req.param(field.getKey(), field.getValue().asString());
        } else {
            body(req, sample);
        }
        return req.header("X-Device-Id", "D-PAIR-1");
    }

    /** HTTP 状态 + 业务码；处理方法抛出、没有统一处理的（测试容器里没接的下游），两边抛同一种才算相同。 */
    private String answer(MockHttpServletRequestBuilder req, String[] owner, String key) throws Exception {
        if (owner != null) as(owner, req).header("Idempotency-Key", key);
        try {
            var resp = mvc.perform(req).andReturn().getResponse();
            String text = resp.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            return resp.getStatus() + "/" + (text.startsWith("{") ? json.readTree(text).path("code").asString() : "");
        } catch (Exception e) {
            Throwable root = e;
            while (root.getCause() != null) root = root.getCause();
            return root.getClass().getSimpleName();
        }
    }

    // ------------------------------------------------------------------ AC6

    /** 对照表每一对各请求一次：未登录（认证）、新模型门店店主（准入、权限、校验），HTTP 状态与业务码必须相同。 */
    @Test
    void both_forms_answer_the_same() throws Exception {
        String[] owner = newModelOwner("15965032001");
        List<String> different = new ArrayList<>();
        int n = 0;
        for (var p : RetailMethodPairsTest.pairs()) {
            n++;
            for (String[] who : new String[][] {null, owner}) {
                String was = answer(form(p.oldMethod(), p.oldPath(), p.sample()), who, "PAIR-OLD-" + n);
                String now = answer(form(p.newMethod(), p.newPath(), p.sample()), who, "PAIR-NEW-" + n);
                boolean oldDenied = who != null && "OLD_DENIED".equals(p.admission());
                if (oldDenied ? was.equals(now) : !was.equals(now)) {
                    different.add(p.label() + (who == null ? " 未登录" : " 店主") + "：旧 " + was + "，新 " + now);
                }
            }
        }
        assertEquals(List.of(), different);
    }

    private static JsonNode item(JsonNode items, String scene) {
        return items.valueStream().filter(i -> scene.equals(i.path("scene").asText())).findFirst()
                .map(i -> i.path("switches")).orElse(tools.jackson.databind.node.MissingNode.getInstance());
    }

    /** 用新写法写进去，用原来的读接口读得到；旧写法照常可用。 */
    @Test
    void writes_through_the_new_form_are_read_back_through_the_old_one() throws Exception {
        String[] o = newModelOwner("15965032002");

        // 通知邮箱：新写法写，旧写法再改回去
        assertEquals("a@example.com", ok(o, body(post("/biz/notify/email/update"), "{\"email\":\"a@example.com\"}"))
                .path("email").asText());
        assertEquals("a@example.com", ok(o, get("/biz/notify/setting")).path("email").asText());
        assertEquals("b@example.com", ok(o, body(put("/biz/notify/email"), "{\"email\":\"b@example.com\"}"))
                .path("email").asText());

        // 收款推送没设过时关着，打开后读得到；发不出去的通道存不进去；零售店看不到服务业的三件事
        JsonNode items = ok(o, get("/biz/notify/setting")).path("items");
        assertFalse(item(items, "MERCHANT_COLLECTION_RECEIVED").path("PUSH").asBoolean(true));
        assertTrue(item(items, "AFTER_SALE_APPLIED").path("MAIL").isMissingNode());
        assertTrue(item(items, "SERVICE_TASK_NOTICE").isMissingNode());
        String on = "{\"scene\":\"MERCHANT_COLLECTION_RECEIVED\",\"channel\":\"%s\",\"enabled\":true}";
        assertTrue(item(ok(o, body(post("/biz/notify/setting/update"), on.formatted("PUSH"))).path("items"),
                "MERCHANT_COLLECTION_RECEIVED").path("PUSH").asBoolean());
        assertNotEquals(0, json.readTree(mvc.perform(as(o, body(post("/biz/notify/setting/update"),
                on.formatted("MAIL")))).andReturn().getResponse().getContentAsString()).path("code").asInt());
        // 顾客消息：没设过照平台，关掉读得到；不属于哪家店的不列
        JsonNode customer = ok(o, get("/biz/notify/setting")).path("customerItems");
        assertTrue(item(customer, "ORDER_ARRIVED").path("PUSH").asBoolean());
        assertFalse(item(customer, "ENTITLEMENT_USED").path("PUSH").asBoolean(true));
        assertTrue(item(customer, "NEW_GOODS_ON_SALE").isMissingNode());
        customer = ok(o, body(post("/biz/notify/setting/update"),
                "{\"scene\":\"ORDER_ARRIVED\",\"channel\":\"PUSH\",\"enabled\":false}")).path("customerItems");
        assertFalse(item(customer, "ORDER_ARRIVED").path("PUSH").asBoolean(true));
        assertTrue(item(customer, "ORDER_ARRIVED").path("WXSUB").asBoolean());
        jdbc.update("update mch_store set industry_code='SERVICE' where store_no=?", o[1]);
        items = ok(o, get("/biz/notify/setting")).path("items");
        assertTrue(item(items, "SERVICE_TASK_NOTICE").path("PUSH").asBoolean());
        assertEquals(3, ok(o, get("/biz/notify/setting")).path("scenes").size());

        // 会员设置
        boolean before = ok(o, get("/biz/member-settings")).path("autoJoinOnOrder").asBoolean();
        assertEquals(!before, ok(o, body(post("/biz/member-settings/update"), "{\"autoJoinOnOrder\":" + !before + "}"))
                .path("autoJoinOnOrder").asBoolean());
        assertEquals(!before, ok(o, get("/biz/member-settings")).path("autoJoinOnOrder").asBoolean());

        // 收银口令开关：守卫判权的接口走映射表，新写法到的就是原来的处理方法
        var viaNew = mvc.perform(as(o, body(post("/biz/auth/pos-pin/policy/update"), "{\"enabled\":true}"))).andReturn();
        assertEquals("setPolicy", ((HandlerMethod) viaNew.getHandler()).getMethod().getName());
        assertTrue(((HandlerMethod) viaNew.getHandler())
                .hasMethodAnnotation(org.springframework.web.bind.annotation.PutMapping.class));
        JsonNode policy = json.readTree(viaNew.getResponse().getContentAsString());
        assertEquals(0, policy.path("code").asInt(-1), policy.toString());
        assertTrue(ok(o, get("/biz/auth/pos-pin")).path("enabled").asBoolean());

        // 查询改 GET：与原来的 POST 查询同一个结果
        String orderNo = "OS261222999999";
        var byPost = mvc.perform(as(o, body(post("/biz/store-orders/refunds/get"), "{\"storeOrderNo\":\"" + orderNo + "\"}")))
                .andReturn().getResponse().getContentAsString();
        var byGet = mvc.perform(as(o, get("/biz/store-orders/refund").param("storeOrderNo", orderNo)))
                .andReturn().getResponse().getContentAsString();
        assertEquals(json.readTree(byPost), json.readTree(byGet));
        // 少了必填参数：两种写法被同一个校验拒掉，回的状态与业务码相同
        String refundGet = answer(get("/biz/store-orders/refund"), o, "NOARG-1");
        assertEquals(answer(body(post("/biz/store-orders/refunds/get"), "{}"), o, "NOARG-2"), refundGet);
        assertTrue(!refundGet.endsWith("/0"), refundGet);
        String splitGet = answer(get("/biz/store-orders/split-plan"), o, "NOARG-3");
        assertEquals(answer(body(post("/biz/store-orders/split-plans/get"), "{}"), o, "NOARG-4"), splitGet);
        assertTrue(!splitGet.endsWith("/0"), splitGet);
    }

    // ------------------------------------------------------------------ AC4、AC5

    private String handler(String[] owner, MockHttpServletRequestBuilder req) throws Exception {
        var handler = mvc.perform(as(owner, req).header("Idempotency-Key", "ROUTE-1")).andReturn().getHandler();
        assertNotNull(handler, "请求没有到处理方法");
        var method = (HandlerMethod) handler;
        return method.getBeanType().getSimpleName() + "#" + method.getMethod().getName();
    }

    /**
     * 现状（评审 A6）：分流条件 {@code params = "model=unified"} 只看查询串。{@code model} 放进 JSON 请求体，
     * 四个地址全部落到旧模型的处理器；保存接口会把新模型的请求体按旧结构解析。
     */
    @Test
    void model_in_the_json_body_lands_on_the_old_handler() throws Exception {
        String[] o = newModelOwner("15965032003");
        String inBody = "{\"model\":\"unified\",\"activityNo\":\"A1\",\"expectedRevision\":0,\"status\":\"PAUSED\",\"reason\":\"r\"}";
        assertEquals("BizActivityController#activities", handler(o, body(get("/biz/activities"), inBody)));
        assertEquals("BizActivityController#save", handler(o, body(post("/biz/activities"), inBody)));
        assertEquals("BizActivityController#activity", handler(o, body(get("/biz/activity").param("activityNo", "A1"), inBody)));
        assertEquals("BizActivityController#setStatus", handler(o, body(put("/biz/activity/status"), inBody)));
        assertEquals("BizActivityController#setStatus", handler(o, body(post("/biz/activity/status/update"), inBody)));

        // 放在查询串才分流到新模型
        assertEquals("BizVersionedActivityController#list", handler(o, get("/biz/activities").param("model", "unified")));
        assertEquals("BizVersionedActivityController#save",
                handler(o, body(post("/biz/activities").param("model", "unified"), inBody)));
        assertEquals("BizVersionedActivityController#status",
                handler(o, body(put("/biz/activity/status").param("model", "unified"), inBody)));
    }

    /** 新模型的独立地址不带 {@code model} 也到新模型的处理器，结果与靠查询串分流的旧写法相同。 */
    @Test
    void unified_addresses_reach_the_new_model_without_a_query_string() throws Exception {
        String[] o = newModelOwner("15965032004");
        String status = "{\"activityNo\":\"A1\",\"expectedRevision\":0,\"status\":\"PAUSED\",\"reason\":\"r\"}";
        assertEquals("BizVersionedActivityController#find", handler(o, get("/biz/unified-activity/list")));
        assertEquals("BizVersionedActivityController#saveDraft", handler(o, body(post("/biz/unified-activity/update"), "{}")));
        assertEquals("BizVersionedActivityController#get", handler(o, get("/biz/unified-activity/get").param("activityNo", "A1")));
        assertEquals("BizVersionedActivityController#publishDraft", handler(o,
                body(post("/biz/unified-activity/publish"), "{\"activityNo\":\"A1\",\"expectedRevision\":0}")));
        assertEquals("BizVersionedActivityController#updateStatus",
                handler(o, body(post("/biz/unified-activity/status/update"), status)));

        JsonNode viaOld = ok(o, get("/biz/activities").param("model", "unified"));
        JsonNode viaNew = ok(o, get("/biz/unified-activity/list"));
        assertEquals(viaOld, viaNew);
        // 活动号不存在：两种写法同一个业务码
        String old = mvc.perform(as(o, get("/biz/activity").param("activityNo", "A-NONE").param("model", "unified")))
                .andReturn().getResponse().getContentAsString();
        String now = mvc.perform(as(o, get("/biz/unified-activity/get").param("activityNo", "A-NONE")))
                .andReturn().getResponse().getContentAsString();
        assertEquals(json.readTree(old).path("code"), json.readTree(now).path("code"));
    }
}
