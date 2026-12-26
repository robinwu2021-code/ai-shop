package ai.neargo.shop.scenario;

import ai.neargo.shop.support.MerchantApplications;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.support.TestPlan;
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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 门店级访问：<b>只被授权到 A 店的店员，动不了同主体 B 店的资源</b>。
 *
 * <p>主体级校验（{@code requireMerchantNo}）只挡得住别家商家；同一主体下换个门店号，
 * 它照样放行。这里每条都用同一个夹具：一个主体、两家店（A 默认店 / B 分店），
 * 一个只在 A 店做店长（MANAGER）的店员 —— 断言他在 B 店被拒、在 A 店照常。
 *
 * <p>只断言「B 被拒」不够：把闸写成「一律拒」也能过。所以每条都带 A 店的正例。
 *
 * <p>线下卖出、库存同步只在配了库存服务时装配（TDD-进销存独立服务与多业态 §2.36）。这里配一个连不上的地址：
 * 门店范围在商城这一侧先判，B 店不出商城就被拒；A 店放过去，到服务那一步因连不上而失败 —— 只要不是 10403 就说明闸放行了。
 */
@SpringBootTest(properties = {
        "shop.inventory.service.base-url=http://127.0.0.1:9",
        "shop.inventory.service.app-key=test-key",
        "shop.inventory.service.app-secret=test-secret",
})
@ActiveProfiles("test")
@DisplayName("门店级访问：店员只能动被授权的店")
class StoreLevelAccessFlowTest {

    private static final AtomicInteger SEQ = new AtomicInteger();
    private static final int FORBIDDEN = 10403;

    @Autowired
    private ai.neargo.shop.common.OtpStore otpStore;
    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private ai.neargo.shop.merchant.plan.mapper.PlanMappers.EntityPlanMapper planMapper;
    @Autowired
    private JdbcTemplate jdbc;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    /** 一个主体两家店，店员只在 A 店做店长 */
    private record Shop(String owner, String staff, String entityNo, String storeA, String storeB) {
    }

    // ---------------------------------------------------------------- 预约排期

    @Test
    @DisplayName("★★★ 预约排期：B 店的时段看不了、开不了、停不了；A 店照常")
    void appointmentSlotsAreStoreScoped() throws Exception {
        Shop s = shop();
        long now = System.currentTimeMillis();
        String range = "?from=" + now + "&to=" + (now + 7 * 86_400_000L);
        String slot = "{\"startAt\":" + (now + 3_600_000L) + ",\"endAt\":" + (now + 7_200_000L)
                + ",\"capacity\":1}";

        assertThat(code(get("/biz/stores/" + s.storeB() + "/appointment-slots" + range), s.staff()))
                .as("GET 此前连主体都不判，任何商家都能读任何店的档期").isEqualTo(FORBIDDEN);
        assertThat(code(get("/biz/stores/" + s.storeA() + "/appointment-slots" + range), s.staff())).isZero();

        assertThat(code(post("/biz/stores/" + s.storeB() + "/appointment-slots").content(slot), s.staff()))
                .isEqualTo(FORBIDDEN);
        assertThat(code(post("/biz/stores/" + s.storeA() + "/appointment-slots").content(slot), s.staff()))
                .isZero();

        String slotOfB = data(post("/biz/stores/" + s.storeB() + "/appointment-slots").content(slot), s.owner())
                .get("slotNo").asString();
        assertThat(code(post("/biz/appointment-slots/" + slotOfB + "/close"), s.staff()))
                .as("停 B 店的时段同样是动 B 店").isEqualTo(FORBIDDEN);
    }

    @Test
    @DisplayName("★★★ 排期入口：看当前门店有没有上门服务商品、开没开过时段；B 店的看不了")
    void appointmentEntryIsStoreScoped() throws Exception {
        Shop s = shop();
        assertThat(code(entry(s.storeB()), s.staff())).isEqualTo(FORBIDDEN);
        assertEntry(s, s.storeA(), false, false);

        // 到店核销也是服务，但用不上排期
        seedGoods(s, s.storeA(), "[\"STORE_VERIFY\"]", "APPROVED", 1, 0);
        // 删掉的不算
        seedGoods(s, s.storeA(), "[\"APPOINTMENT\"]", "APPROVED", 1, 1);
        assertEntry(s, s.storeA(), false, false);

        // 草稿、没上架也算：店主通常先开好时段再上架
        seedGoods(s, s.storeA(), "[\"STORE_VERIFY\",\"APPOINTMENT\"]", "DRAFT", 0, 0);
        assertEntry(s, s.storeA(), true, false);
        assertEntry(s, s.storeB(), false, false);
    }

    @Test
    @DisplayName("★★★ 排期入口：开过时段的店，停约、过期之后仍算开过")
    void appointmentEntryRemembersClosedAndExpiredSlots() throws Exception {
        Shop s = shop();
        long now = System.currentTimeMillis();
        String slotNo = data(post("/biz/stores/" + s.storeB() + "/appointment-slots").content("{\"startAt\":"
                + (now + 3_600_000L) + ",\"endAt\":" + (now + 7_200_000L) + ",\"capacity\":1}"), s.owner())
                .get("slotNo").asString();
        assertEntry(s, s.storeB(), false, true);
        assertEntry(s, s.storeA(), false, false);

        jdbc.update("update mch_appointment_slot set status='CLOSED', start_at=?, end_at=? where slot_no=?",
                now - 7_200_000L, now - 3_600_000L, slotNo);
        assertEntry(s, s.storeB(), false, true);
    }

    // ---------------------------------------------------------------- 送货方式

    @Test
    @DisplayName("★★★ 送货方式：B 店的读不了、改不了；A 店（含 default）照常")
    void fulfillmentSettingsAreStoreScoped() throws Exception {
        Shop s = shop();
        String body = "{\"storeNo\":\"" + s.storeB() + "\",\"channels\":[{\"channel\":\"STORE_PICKUP\",\"enabled\":true}]}";

        assertThat(code(put("/biz/store/fulfillment").content(body), s.staff()))
                .as("改 B 店送货方式").isEqualTo(FORBIDDEN);
        assertThat(code(get("/biz/store/fulfillment").param("storeNo", s.storeB()), s.staff())).isEqualTo(FORBIDDEN);

        assertThat(code(get("/biz/store/fulfillment").param("storeNo", s.storeA()), s.staff())).isZero();
        assertThat(code(get("/biz/store/fulfillment").param("storeNo", "default"), s.staff()))
                .as("default = 主体默认店 = A 店，他有权").isZero();
        assertThat(code(put("/biz/store/fulfillment").content(body), s.owner()))
                .as("老板改 B 店照常 —— 闸只拦没授权的人").isZero();
    }

    // ---------------------------------------------------------------- 自提点

    @Test
    @DisplayName("★★ 自提点：B 店的候选看不了；A 店照常")
    void pickupPointsAreStoreScoped() throws Exception {
        Shop s = shop();
        assertThat(code(get("/biz/pickup-points/candidates?storeNo=" + s.storeB()), s.staff()))
                .isEqualTo(FORBIDDEN);
        assertThat(code(get("/biz/pickup-points/candidates?storeNo=" + s.storeA()), s.staff())).isZero();
    }

    // ---------------------------------------------------------------- 线下卖出

    @Test
    @DisplayName("★★ 线下卖出：B 店的流水看不了；A 店照常")
    void offlineSaleIsStoreScoped() throws Exception {
        Shop s = shop();
        assertThat(code(get("/biz/store/" + s.storeB() + "/offline-sale"), s.staff())).isEqualTo(FORBIDDEN);
        assertThat(code(get("/biz/store/" + s.storeA() + "/offline-sale"), s.staff())).isNotEqualTo(FORBIDDEN);
    }

    // ---------------------------------------------------------------- 库存同步

    @Test
    @DisplayName("★★ 库存同步：B 店的同步状态、可售规则、库存总览看不了；A 店照常")
    void stockSyncIsStoreScoped() throws Exception {
        Shop s = shop();
        for (String path : List.of("/stock-sync", "/sell-rules", "/stock-alignment")) {
            assertThat(code(get("/biz/store/" + s.storeB() + path), s.staff()))
                    .as("B 店 " + path).isEqualTo(FORBIDDEN);
            assertThat(code(get("/biz/store/" + s.storeA() + path), s.staff()))
                    .as("A 店 " + path).isNotEqualTo(FORBIDDEN);
        }
    }

    // ---------------------------------------------------------------- 售后

    @Test
    @DisplayName("★★★ 售后：B 店的单列表里看不到、驳回不了；A 店照常")
    void afterSaleIsStoreScoped() throws Exception {
        Shop s = shop();
        String asA = seedAfterSale(s, s.storeA());
        String asB = seedAfterSale(s, s.storeB());

        List<String> listed = new ArrayList<>();
        data(get("/biz/after-sale"), s.staff()).forEach(n -> listed.add(n.get("afterSaleNo").asString()));
        assertThat(listed).as("列表按他能动的店过滤").contains(asA).doesNotContain(asB);

        List<String> ownerListed = new ArrayList<>();
        data(get("/biz/after-sale"), s.owner()).forEach(n -> ownerListed.add(n.get("afterSaleNo").asString()));
        assertThat(ownerListed).as("老板看全部").contains(asA, asB);

        String reject = "{\"remark\":\"不符合退款条件\"}";
        assertThat(code(post("/biz/after-sale/" + asB + "/reject").content(reject), s.staff()))
                .isEqualTo(FORBIDDEN);
        assertThat(jdbc.queryForObject("select status from ord_after_sale where after_sale_no=?",
                String.class, asB)).as("被拒的那一下什么都没落").isEqualTo("APPLIED");
        for (String action : List.of("approve", "receive", "confirm-refund")) {
            assertThat(code(post("/biz/after-sale/" + asB + "/" + action).content("{}"), s.staff()))
                    .as("B 店售后的 %s", action).isEqualTo(FORBIDDEN);
        }

        assertThat(code(post("/biz/after-sale/" + asA + "/reject").content(reject), s.staff())).isZero();
    }

    // ---------------------------------------------------------------- 夹具

    private Shop shop() throws Exception {
        int seq = SEQ.incrementAndGet();
        String ownerPhone = "196017700%02d".formatted(seq);
        String staffPhone = "196017701%02d".formatted(seq);
        String owner = merchant(ownerPhone, "门店级访问-" + seq);
        String entityNo = data(get("/biz/context"), owner).get("merchantNo").asString();
        TestPlan.grantPro(planMapper, entityNo);

        String storeA = data(get("/biz/store/list"), owner).get(0).get("storeNo").asString();
        String storeB = data(post("/biz/store/create").content(
                "{\"name\":\"门店级访问分店-" + seq + "\",\"address\":\"某某路 8 号\"}"), owner)
                .get("storeNo").asString();

        String accountNo = data(post("/biz/staff").content("{\"loginPhone\":\"" + staffPhone + "\"}"), owner)
                .get("mchAccountNo").asString();
        mvc().perform(post("/biz/staff/store")
                        .header("Authorization", "Bearer " + owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mchAccountNo\":\"" + accountNo + "\",\"storeNo\":\"" + storeA + "\",\"role\":\"MANAGER\"}"))
                .andExpect(jsonPath("$.code").value(0));
        String staff = TestLogin.merchantStaff(mvc(), json, otpStore, staffPhone);
        return new Shop(owner, staff, entityNo, storeA, storeB);
    }

    /** 一张落在指定门店的子单 + 一张待处理（APPLIED）的仅退款售后 */
    private String seedAfterSale(Shop s, String storeNo) {
        String k = "SLA" + SEQ.incrementAndGet() + "-" + System.nanoTime() % 1_000_000;
        String order = "ORD-" + k;
        String sub = "SUB-" + k;
        String as = "AS-" + k;
        jdbc.update("insert into ord_pay_group(pay_group_no,user_no,status,pay_amount,goods_amount,currency,tenant_no,"
                + "created_at,updated_at) values (?, 'U-SLA', 'PAID', 1000, 1000, 'CNY', 'MAIN', now(), now())", order);
        jdbc.update("insert into ord_store_order(store_order_no, pay_group_no, user_no, entity_no, store_no, fulfillment,"
                + " status, pay_amount, created_at, updated_at) values (?, ?, 'U-SLA', ?, ?, 'EXPRESS',"
                + " 'WAIT_FULFILL', 1000, now(), now())", sub, order, s.entityNo(), storeNo);
        jdbc.update("insert into ord_after_sale (after_sale_no, store_order_no, pay_group_no, user_no, entity_no, type,"
                + " status, reason, refund_minor, tenant_no, deleted, version, created_at, updated_at)"
                + " values (?, ?, ?, 'U-SLA', ?, 'REFUND', 'APPLIED', '测试', 100, 'MAIN', 0, 0, now(), now())",
                as, sub, order, s.entityNo());
        return as;
    }

    private static MockHttpServletRequestBuilder entry(String storeNo) {
        return get("/biz/appointment-slot/entry").param("storeNo", storeNo);
    }

    private void assertEntry(Shop s, String storeNo, boolean goods, boolean slots) throws Exception {
        JsonNode entry = data(entry(storeNo), s.owner());
        assertThat(entry.get("hasAppointmentGoods").asBoolean()).as("上门服务商品").isEqualTo(goods);
        assertThat(entry.get("hasSlots").asBoolean()).as("开过时段").isEqualTo(slots);
    }

    private void seedGoods(Shop s, String storeNo, String fulfillments, String audit, int onSale, int deleted) {
        jdbc.update("insert into prd_goods(goods_no,entity_no,store_no,title,type,fulfillments,audit_status,on_sale,"
                + "tenant_no,deleted,version,created_at,updated_at) values (?,?,?,'上门服务','SERVICE',?,?,?,"
                + "'MAIN',?,0,now(),now())", "G-SLA" + SEQ.incrementAndGet() + System.nanoTime() % 1_000_000,
                s.entityNo(), storeNo, fulfillments, audit, onSale, deleted);
    }

    private MockHttpServletRequestBuilder atStore(MockHttpServletRequestBuilder req, String storeNo) {
        return req.header("X-Store-No", storeNo);
    }

    private JsonNode envelope(MockHttpServletRequestBuilder req, String token) throws Exception {
        return json.readTree(mvc().perform(req.header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getContentAsString());
    }

    private int code(MockHttpServletRequestBuilder req, String token) throws Exception {
        return envelope(req, token).get("code").asInt();
    }

    private JsonNode data(MockHttpServletRequestBuilder req, String token) throws Exception {
        JsonNode env = envelope(req, token);
        assertThat(env.get("code").asInt()).as("夹具这一步应当成功，msg=%s", env.get("msg")).isZero();
        return env.get("data");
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
                        .contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"))
                .andExpect(jsonPath("$.code").value(0));
        return TestLogin.merchantOwner(mvc(), json, otpStore, phone);
    }
}
