package ai.neargo.shop.gateway.biz;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.commerce.api.common.CommerceModel;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.invbridge.OfflineSaleRemote;
import java.util.List;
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
 * TDD-pocket接口路径对齐 §5：新模型门店上新旧路径结果一致、准入一致。
 *
 * <p>{@code webAppContextSetup} 不装 {@code FilterRegistrationBean} 的过滤器，这里显式把别名过滤器排在安全链前面。
 */
@SpringBootTest(
        properties = {
            "shop.auth.token-store=db",
            "shop.pos-pin.pepper=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "shop.sms.stub=true",
            // 线下卖出只在配了库存服务时装配；地址连不上，真正的转发由下面的 offlineSales 顶替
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
class NoIdPathAliasFlowTest {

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
                        .content("{\"storeName\":\"Alias shop\"}"))
                .andReturn().getResponse().getContentAsString()).path("data");
        String store = profile.path("currentStoreNo").asText();
        assertFalse(store.isBlank(), profile.toString());
        jdbc.update("update mch_store set commerce_model='STORE_V1', business_type_code='RETAIL' where store_no=?",
                store);
        return new String[] {login(phone), store};
    }

    private JsonNode call(String token, String store, MockHttpServletRequestBuilder req) throws Exception {
        req.header("Authorization", "Bearer " + token);
        if (store != null) req.header("X-Store-No", store);
        var resp = mvc.perform(req).andReturn().getResponse();
        JsonNode env = json.readTree(resp.getContentAsString());
        // 没到控制器的空返回也会被 asInt() 读成 0（成功），所以必须真有 code
        assertTrue(env.path("code").isInt(), "HTTP " + resp.getStatus() + " 没有返回 code：" + resp.getContentAsString());
        return env;
    }

    private JsonNode ok(String token, String store, MockHttpServletRequestBuilder req) throws Exception {
        JsonNode env = call(token, store, req);
        assertEquals(0, env.path("code").asInt(-1), env.toString());
        return env.path("data");
    }

    private static MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder req, String content) {
        return req.contentType(MediaType.APPLICATION_JSON).content(content);
    }

    /**
     * 编号取到后默认从 body 删掉。现有请求体自己也声明了这个字段的，不登记在第 5 列就会被静默清空 ——
     * 用处理方法的真实签名逐行核对（本容器装得到的控制器；插件的由各插件契约测试覆盖）。
     */
    @Test
    void kept_fields_match_the_real_request_bodies() throws Exception {
        var mapping = context.getBean("requestMappingHandlerMapping",
                org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping.class);
        java.util.Map<String, java.lang.reflect.Method> handlers = new java.util.HashMap<>();
        mapping.getHandlerMethods().forEach((info, handler) -> info.getPatternValues().forEach(pattern ->
                info.getMethodsCondition().getMethods().forEach(verb ->
                        handlers.put(verb + " " + pattern.replaceAll("\\{[^}]+}", "{}"), handler.getMethod()))));
        var wrong = new java.util.ArrayList<String>();
        int checked = 0;
        for (var a : aliases.aliases()) {
            var method = handlers.get(a.targetMethod() + " " + a.template().replaceAll("\\{[^}]+}", "{}"));
            if (method == null) continue;
            checked++;
            var declared = new java.util.TreeSet<String>();
            for (var p : method.getParameters()) {
                if (p.isAnnotationPresent(org.springframework.web.bind.annotation.RequestBody.class)) {
                    json.acceptJsonFormatVisitor(json.constructType(p.getParameterizedType()),
                            new tools.jackson.databind.jsonFormatVisitors.JsonFormatVisitorWrapper.Base() {
                                @Override
                                public tools.jackson.databind.jsonFormatVisitors.JsonObjectFormatVisitor expectObjectFormat(
                                        tools.jackson.databind.JavaType type) {
                                    return new tools.jackson.databind.jsonFormatVisitors.JsonObjectFormatVisitor.Base(getContext()) {
                                        @Override
                                        public void optionalProperty(tools.jackson.databind.BeanProperty prop) {
                                            declared.add(prop.getName());
                                        }

                                        @Override
                                        public void property(tools.jackson.databind.BeanProperty prop) {
                                            declared.add(prop.getName());
                                        }
                                    };
                                }
                            });
                }
            }
            var expected = new java.util.TreeSet<String>();
            for (String name : declared) if (a.template().contains("{" + name + "}")) expected.add(name);
            if (!expected.equals(new java.util.TreeSet<>(a.kept()))) wrong.add(a.path() + " 应登记 " + expected + "，现为 " + a.kept());
        }
        assertEquals(java.util.List.of(), wrong);
        // 只防「处理方法一个都没对上」，门槛不跟着精确数走：表随旧接口下线变短（955 行 → 812 行，12-23 核对到 438），
        // 对得上的只有本容器装得到的控制器，插件的行不在内
        assertTrue(checked > 400, "核对到的行太少：" + checked);
    }

    /**
     * 全表新旧等价（TDD-接口路径不带参数-全量 AC3）：每一行用新 URL 与旧 URL 各请求一次，HTTP 状态与业务码必须相同。
     * 未登录跑全部行，覆盖三端的认证；店主登录后跑全部查询，覆盖门店准入与权限码（写操作会改数据，不在这里跑）。
     */
    @Test
    void every_row_answers_the_same_on_both_urls() throws Exception {
        String[] owner = newModelOwner("15965031031");
        var different = new java.util.ArrayList<String>();
        for (var a : aliases.aliases()) {
            var values = new java.util.LinkedHashMap<String, String>();
            var m = java.util.regex.Pattern.compile("\\{([A-Za-z]+)}").matcher(a.template());
            while (m.find()) values.put(m.group(1), "storeNo".equals(m.group(1)) ? owner[1] : "X1");
            different.addAll(compare(a, values, null));
            if ("GET".equals(a.targetMethod())) different.addAll(compare(a, values, owner));
        }
        assertEquals(java.util.List.of(), different);
    }

    private java.util.List<String> compare(NoIdPathAliasFilter.Alias a, java.util.Map<String, String> values,
            String[] owner) throws Exception {
        String old = a.template();
        for (var v : values.entrySet()) old = old.replace("{" + v.getKey() + "}", v.getValue());
        var before = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(
                org.springframework.http.HttpMethod.valueOf(a.targetMethod()), java.net.URI.create(old));
        var after = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(
                org.springframework.http.HttpMethod.valueOf(a.method()), java.net.URI.create(a.path()));
        if (!"GET".equals(a.targetMethod())) body(before, "{}");
        if ("GET".equals(a.method())) values.forEach(after::param);
        else body(after, json.writeValueAsString(values));
        String was = answer(before, owner), now = answer(after, owner);
        return was.equals(now) ? java.util.List.of()
                : java.util.List.of(a.method() + " " + a.path() + (owner == null ? " 未登录" : " 店主") + "：旧 " + was + "，新 " + now);
    }

    private String answer(MockHttpServletRequestBuilder req, String[] owner) throws Exception {
        if (owner != null) req.header("Authorization", "Bearer " + owner[0]).header("X-Store-No", owner[1]);
        try {
            var resp = mvc.perform(req).andReturn().getResponse();
            String text = resp.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            return resp.getStatus() + "/" + (text.startsWith("{") ? json.readTree(text).path("code").asString() : "");
        } catch (Exception e) {
            // 处理方法抛出、没有统一处理的（测试容器里没接的下游）：两边抛同一种才算相同
            Throwable root = e;
            while (root.getCause() != null) root = root.getCause();
            return root.getClass().getSimpleName();
        }
    }

    @Test
    void new_paths_behave_like_old_ones_on_a_new_model_store() throws Exception {
        String[] o = newModelOwner("15965031001");
        String[] other = newModelOwner("15965031002");

        // 读：编号走查询串，与旧路径同一份数据
        String member = ok(o[0], o[1], body(post("/biz/members"), "{\"phone\":\"15965031021\",\"remark\":\"甲\"}"))
                .path("memberNo").asText();
        JsonNode viaOld = ok(o[0], o[1], get("/biz/members/" + member));
        JsonNode viaNew = ok(o[0], o[1], get("/biz/member").param("memberNo", member));
        assertEquals(viaOld, viaNew);
        assertNotEquals(0, call(other[0], other[1], get("/biz/member").param("memberNo", member)).path("code").asInt(),
                "别家门店照旧看不到");

        // 写：编号进 body；门店号不传取 X-Store-No 的那一类之外，body 其余字段原样到达
        String clerk = ok(o[0], o[1], body(post("/biz/staff"), "{\"loginPhone\":\"15965031003\"}"))
                .path("mchAccountNo").asText();
        ok(o[0], o[1], body(post("/biz/staff/store"),
                "{\"mchAccountNo\":\"" + clerk + "\",\"storeNo\":\"" + o[1] + "\",\"role\":\"CLERK\"}"));
        JsonNode roster = ok(o[0], o[1], get("/biz/store/staff-roster")).path("staff");
        boolean granted = false;
        for (JsonNode s : roster) granted |= clerk.equals(s.path("staffId").asText()) && s.path("roles").toString().contains("CLERK");
        assertTrue(granted, roster.toString());

        // 别家门店的店主拿新路径改不了这名员工
        assertNotEquals(0, call(other[0], other[1], body(post("/biz/staff/status"),
                "{\"mchAccountNo\":\"" + clerk + "\",\"active\":false}")).path("code").asInt());
        // 缺编号回 400
        assertEquals(400, mvc.perform(get("/biz/member").header("Authorization", "Bearer " + o[0])
                .header("X-Store-No", o[1])).andReturn().getResponse().getStatus());
    }

    /** 22 号 D4 第一批：POST /biz/store-order/get 与 GET /biz/store-orders/{no} 走同一个处理器（准入、权限同判），应答不缓存 */
    @Test
    void d4_post_paths_reach_the_same_handler_as_the_old_get() throws Exception {
        String[] o = newModelOwner("15965031041");
        JsonNode viaOld = call(o[0], o[1], get("/biz/store-orders/OD261214999999"));
        var resp = mvc.perform(body(post("/biz/store-order/get"), "{\"storeOrderNo\":\"OS261214999999\"}")
                .header("Authorization", "Bearer " + o[0]).header("X-Store-No", o[1])).andReturn().getResponse();
        assertEquals(viaOld, json.readTree(resp.getContentAsString()));
        assertNotEquals(0, viaOld.path("code").asInt(), "没有这张单");
        assertEquals("no-store", resp.getHeader("Cache-Control"));
        assertEquals(400, mvc.perform(body(post("/biz/store-order/get"), "{}").header("Authorization", "Bearer " + o[0])
                .header("X-Store-No", o[1])).andReturn().getResponse().getStatus());
    }

    @Test
    void handheld_sync_endpoints_are_admitted_on_a_new_model_store() throws Exception {
        String[] o = newModelOwner("15965031011");
        var plan = new FoundationQueryFacade.Source("SRC1", "PURCHASE", "P1", "PV1", "PRO", "專業版", false,
                1L, 1_900_000_000_000L, null, List.of());
        when(foundation.subscription(any(), any())).thenReturn(new FoundationQueryFacade.Subscription(
                o[1], CommerceModel.values()[0], 1L, null, plan, List.of(plan), 1_800_000_000_000L, null, true, null));
        ok(o[0], o[1], get("/biz/store/plan-status"));
        ok(o[0], o[1], get("/biz/store/staff-roster"));
        ok(o[0], o[1], get("/biz/store/snapshots/members"));
    }

    /** 链路 review 修掉的缺陷（TDD-pocket接口路径对齐 §3）：空 body 不再默认成停用 / 清零，路径门店必须是当前门店 */
    @Test
    void review_fixes_reject_empty_bodies_and_foreign_store_paths() throws Exception {
        String first = login("15965031031");
        String a = json.readTree(mvc.perform(post("/biz/merchant/quick-start")
                        .header("Authorization", "Bearer " + first).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeName\":\"Review A\"}"))
                .andReturn().getResponse().getContentAsString()).path("data").path("currentStoreNo").asText();
        String token = login("15965031031");
        String b = ok(token, a, body(post("/biz/store/create"), "{\"name\":\"Review B\",\"address\":\"某某路 5 号\"}"))
                .path("storeNo").asText();
        int bad = ai.neargo.shop.common.ErrorCode.BAD_REQUEST.code();
        int forbidden = ai.neargo.shop.common.ErrorCode.FORBIDDEN.code();

        // {} 以前等于 active=false：停用员工并踢下线
        String staff = ok(token, a, body(post("/biz/staff"), "{\"loginPhone\":\"15965031032\"}"))
                .path("mchAccountNo").asText();
        assertEquals(bad, call(token, a, body(post("/biz/staff/status"), "{\"mchAccountNo\":\"" + staff + "\"}"))
                .path("code").asInt());
        // 没带 stock 以前等于把库存设成 0
        assertEquals(bad, call(token, a, body(post("/biz/goods/G-NONE/store-stock"), "{\"skuNo\":\"K1\"}"))
                .path("code").asInt());
        // 没带 onSale 以前等于下架；没带 archived 以前等于取消归档
        assertEquals(bad, call(token, a, body(post("/biz/goods/toggle"), "{\"goodsNo\":\"G-NONE\"}")).path("code").asInt());
        assertEquals(bad, call(token, a, body(post("/biz/my-spec-dim/archive"), "{\"dimNo\":\"D-NONE\"}"))
                .path("code").asInt());
        // 权限码按 X-Store-No=A 判，路径写 B 的线下销售记账、查看、撤销都要拒，且一次也不转给库存服务
        String sale = "{\"lines\":[{\"skuNo\":\"K1\",\"qty\":1}]}";
        assertEquals(forbidden, call(token, a, body(post("/biz/store/" + b + "/offline-sale"), sale)).path("code").asInt());
        assertEquals(forbidden, call(token, a, get("/biz/store/" + b + "/offline-sale")).path("code").asInt());
        assertEquals(forbidden, call(token, a, post("/biz/store/" + b + "/offline-sale/DOC-1/revoke")).path("code").asInt());
        verifyNoInteractions(offlineSales);
        // 本店照常走到库存服务
        when(offlineSales.sell(eq(a), any(), any(), any(), any())).thenReturn("DOC-1");
        when(offlineSales.revoke(a, "DOC-1")).thenReturn("DOC-2");
        assertEquals("DOC-1", ok(token, a, body(post("/biz/store/" + a + "/offline-sale"), sale)).path("docNo").asText());
        ok(token, a, get("/biz/store/" + a + "/offline-sale"));
        verify(offlineSales).list(eq(a), any());
        assertEquals("DOC-2", ok(token, a, post("/biz/store/" + a + "/offline-sale/DOC-1/revoke")).path("docNo").asText());

        // 只授权到 A 店的店长看不到 B 店的货架类目
        ok(token, a, body(post("/biz/staff/store"),
                "{\"mchAccountNo\":\"" + staff + "\",\"storeNo\":\"" + a + "\",\"role\":\"MANAGER\"}"));
        String manager = login("15965031032");
        ok(manager, a, get("/biz/store/categories").param("storeNo", a));
        assertNotEquals(0, call(manager, a, get("/biz/store/categories").param("storeNo", b)).path("code").asInt());
        // pocket 现版本还调旧路径（别名，切换后删）：同样只认本店
        ok(manager, a, get("/biz/store/" + a + "/categories"));
        assertNotEquals(0, call(manager, a, get("/biz/store/" + b + "/categories")).path("code").asInt());
    }
}
