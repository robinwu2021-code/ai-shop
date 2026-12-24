package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.common.config.AbsentTables;
import ai.neargo.shop.merchant.service.MerchantStoreService;
import ai.neargo.shop.merchant.service.MerchantStoreService.AreaCommand;
import ai.neargo.shop.support.CashReceiptFixture;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.trade.entitlement.entity.OrdEntOrderUse;
import ai.neargo.shop.trade.mapper.EntitlementOrderUseMapper;
import ai.neargo.shop.trade.service.OrderService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

/** 正式库没有订单用券、准入策略、社区这几张表（2026-12-23 查过）：普通零售单照样下单、付款、取消、关单 */
@SpringBootTest(properties = "shop.test.context=absent-optional-tables")
@DirtiesContext
@ActiveProfiles("test")
class AbsentOptionalTablesFlowTest {
    private static final String ENTITY = "M0001";

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private OtpStore otp;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private OrderService orders;
    @Autowired private MerchantStoreService stores;
    @Autowired private EntitlementOrderUseMapper uses;

    private MockMvc mvc;

    @BeforeEach
    void likeProduction() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        List.of("ord_ent_order_use", "ord_ent_payment_seal", "ord_ent_authorization", "mch_admission_policy",
                "cmt_community").forEach(table -> jdbc.execute("DROP TABLE IF EXISTS " + table));
        // 演示数据起应用时读过这几张表，「在不在」已经记住了
        ((Map<?, ?>) ReflectionTestUtils.getField(AbsentTables.class, "PRESENT")).clear();
        jdbc.update("UPDATE mch_entity SET legal_form='ENTERPRISE' WHERE entity_no=?", ENTITY);
    }

    @Test
    @DisplayName("主体填了法律形式的店：顾客下单、线上付款，订单转已支付")
    void anOnlineOrderIsPlacedAndPaid() throws Exception {
        String token = login("13208192001");
        String order = place(token);

        new CashReceiptFixture(context).pay(token, order);

        assertThat(status(order)).isEqualTo("PAID");
    }

    @Test
    @DisplayName("顾客取消未付款单")
    void anUnpaidOrderIsCancelled() throws Exception {
        String token = login("13208192002");
        String order = place(token);

        String response = mvc.perform(post("/mp/order/" + order + "/cancel").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"不要了\"}"))
                .andReturn().getResponse().getContentAsString();

        assertThat(json.readTree(response).path("code").asInt()).as(response).isZero();
        assertThat(status(order)).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("超时没付的单自动关掉")
    void anExpiredOrderIsClosed() throws Exception {
        String order = place(login("13208192003"));
        jdbc.update("UPDATE ord_pay_group SET pay_deadline_at=1 WHERE pay_group_no=?", order);

        orders.closeExpiredOrders(System.currentTimeMillis());

        assertThat(status(order)).isEqualTo("CLOSED");
    }

    @Test
    @DisplayName("服务范围里有小区的店：保存、打开资料，小区名查不到就显示编号")
    void aStoreServingACommunityOpensAndSaves() {
        String entity = "M" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("INSERT INTO mch_entity(entity_no,name,status,created_at,updated_at)"
                + " VALUES (?,'小区店','ACTIVE',NOW(),NOW())", entity);
        jdbc.update("INSERT INTO mch_store(entity_no,store_no,name,is_default,created_at,updated_at)"
                + " VALUES (?,?,'小区店',1,NOW(),NOW())", entity, "S" + entity);

        stores.save(entity, null, new MerchantStoreService.SaveCommand(null, null, "08:00-20:00", "测试地址", null,
                List.of(), null, null, null, "PICKUP", List.of(new AreaCommand("COMMUNITY", "C0001", "INCLUDE")), null,
                null));

        assertThat(stores.profile(entity, null).serviceAreas()).singleElement().extracting("name").isEqualTo("C0001");
    }

    @Test
    @DisplayName("真要用券抵单时仍然报缺表，不会悄悄丢掉")
    void usingACouponStillFailsLoudly() {
        assertThatThrownBy(() -> uses.insert(new OrdEntOrderUse())).hasMessageContainingAll("ord_ent_order_use");
    }

    private String place(String token) throws Exception {
        String response = mvc.perform(post("/mp/order").header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"items\":[{\"goodsNo\":\"G0002\",\"skuNo\":\"SK0003\",\"qty\":1}],"
                        + "\"fulfillment\":\"STORE_PICKUP\",\"pickupNo\":\"PP0001\"}"))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(response).path("code").asInt()).as(response).isZero();
        return json.readTree(response).path("data").path("payOrderNo").asString();
    }

    private String login(String phone) throws Exception {
        return TestLogin.consumer(mvc, json, otp, phone);
    }

    private String status(String order) {
        return jdbc.queryForObject("SELECT status FROM ord_pay_group WHERE pay_group_no=?", String.class, order);
    }
}
