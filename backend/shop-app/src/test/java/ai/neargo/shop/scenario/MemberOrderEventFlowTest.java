package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.event.OutboxDispatcher;
import ai.neargo.shop.event.DomainEvent;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.entity.MbrMemberStore;
import ai.neargo.shop.member.mapper.MemberMappers.MemberStoreMapper;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.member.service.impl.MemberOrderEventConsumer;
import ai.neargo.shop.spi.settle.RefundDispatchResult;
import ai.neargo.shop.spi.settle.RefundDispatchResult.DispatchStatus;
import ai.neargo.shop.spi.trade.OrderEvents.AfterSaleRefunded;
import ai.neargo.shop.spi.trade.OrderEvents.StoreOrderPaid;
import ai.neargo.shop.spi.trade.OrderEvents.StoreOrderRefunded;
import ai.neargo.shop.support.CashReceiptFixture;
import ai.neargo.shop.support.RefundExecutions;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.trade.order.refund.service.RefundExecutionStore;
import ai.neargo.shop.trade.order.refund.service.RefundResultService;
import ai.neargo.shop.user.service.PersonService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
 * 付清和退款事件更新会员（TDD-会员消费接付清与退款事件）。门店单直接把事件交给消费者，线上单走真实下单、付款、退款和发件箱；
 * 柜台真实开单收款退款见 {@link MemberMarketingWithoutLegacyTablesTest}。
 */
@SpringBootTest
@ActiveProfiles("test")
class MemberOrderEventFlowTest {

    private static final long DAY = 86_400_000L;
    private static final String STORE = "ST-MOE";
    private static final String PHONE = "13000350001";
    private static final String SKU = "SK0003";

    @Autowired private MemberOrderEventConsumer consumer;
    @Autowired private RefundResultService refunds;
    @Autowired private RefundExecutionStore executions;
    @Autowired private OutboxDispatcher dispatcher;
    @Autowired private MemberService members;
    @Autowired private MemberStoreMapper stores;
    @Autowired private PersonService people;
    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private OtpStore otps;
    @Autowired private JdbcTemplate db;

    private static int seq = 5100;

    private record Buyer(String entity, String person, String user) {
    }

    @ParameterizedTest
    @ValueSource(strings = {"RETAIL", "FOOD", "BEAUTY"})
    @DisplayName("AC1 AC3 AC4 各行业门店单：付清加、部分退只减金额、退完减单数，重复投递不变")
    void storeOrdersCountAndReverse(String caller) {
        Buyer b = buyer();
        long now = System.currentTimeMillis();
        deliver(paid(b, "SO-A" + seq, caller, 5_000, now - DAY));
        deliver(paid(b, "SO-B" + seq, caller, 3_000, now));
        assertSpend(b, 2, 8_000);

        deliver(refunded(b, "SO-B" + seq, caller, "RF-1" + seq, 1_000, 1_000, false, 3_000, now));
        assertSpend(b, 2, 7_000);

        deliver(refunded(b, "SO-B" + seq, caller, "RF-2" + seq, 2_000, 3_000, true, 3_000, now));
        assertSpend(b, 1, 5_000);

        deliver(paid(b, "SO-B" + seq, caller, 3_000, now));
        deliver(refunded(b, "SO-B" + seq, caller, "RF-2" + seq, 2_000, 3_000, true, 3_000, now));
        assertSpend(b, 1, 5_000);
    }

    @Test
    @DisplayName("AC5 退款先于付清处理：门店退款、线上售后退款，最后的数和正常顺序一样")
    void refundBeforePaidEndsUpTheSame() {
        Buyer b = buyer();
        long now = System.currentTimeMillis();
        deliver(refunded(b, "SO-E" + seq, "RETAIL", "RF-E" + seq, 1_000, 1_000, false, 3_000, now));
        deliver(new AfterSaleRefunded("AS-E" + seq, "SO-F" + seq, b.user(), 2_000, b.entity(), STORE, true,
                "CNY", 2_000L, now));
        deliver(paid(b, "SO-E" + seq, "RETAIL", 3_000, now));
        deliver(paid(b, "SO-F" + seq, null, 2_000, now));
        assertSpend(b, 1, 2_000);
    }

    @Test
    @DisplayName("AC8 较早的单后到：最近下单时间不回退，首单时间改成更早的")
    void lateEventKeepsTheLatestOrderTime() {
        Buyer b = buyer();
        long now = System.currentTimeMillis();
        deliver(paid(b, "SO-L1" + seq, "RETAIL", 1_000, now));
        deliver(paid(b, "SO-L2" + seq, "RETAIL", 1_000, now - DAY));
        assertThat(UtcTime.millis(member(b).getLastOrderAt())).isEqualTo(now);
        assertThat(UtcTime.millis(member(b).getFirstOrderAt())).isEqualTo(now - DAY);
        assertThat(UtcTime.millis(store(b).getLastOrderAt())).isEqualTo(now);
        assertThat(UtcTime.millis(store(b).getFirstOrderAt())).isEqualTo(now - DAY);
    }

    @Test
    @DisplayName("AC6 散客、没绑手机号的顾客：不入会，也不报错（报错会一直重试）")
    void walkInAndUnboundAreConsumedQuietly() {
        String entity = "M-MOE-" + (++seq);
        deliver(paid(new Buyer(entity, null, null), "SO-W1" + seq, "RETAIL", 1_000, 1L));
        deliver(paid(new Buyer(entity, null, "U-NO-PERSON"), "SO-W2" + seq, "RETAIL", 1_000, 1L));
        assertThat(db.queryForObject("SELECT COUNT(*) FROM mbr_member WHERE entity_no=?", Long.class, entity)).isZero();
    }

    @Test
    @DisplayName("AC1 AC3 AC7 线上真实下单付款、售后退完：会员只经事件更新")
    void onlineOrderGoesThroughTheSameEntrance() throws Exception {
        Integer stock = db.queryForObject(
                "SELECT sellable_qty FROM prd_store_sku WHERE store_no='' AND sku_no=?", Integer.class, SKU);
        try {
            String token = TestLogin.consumer(mvc(), json, otps, PHONE);
            call(post("/mp/cart/add").content("{\"goodsNo\":\"G0002\",\"skuNo\":\"" + SKU + "\",\"qty\":1}"), token);
            String payOrder = call(post("/mp/order").header("Idempotency-Key", "moe-" + PHONE)
                    .content("{\"fulfillment\":\"STORE_PICKUP\",\"pickupNo\":\"PP0001\"}"), token)
                    .path("payOrderNo").asString();
            new CashReceiptFixture(context).pay(token, payOrder);
            var order = db.queryForMap("SELECT store_order_no,entity_no,pay_amount FROM ord_store_order"
                    + " WHERE pay_group_no=?", payOrder);
            String person = people.resolveOrCreateByPhone(PHONE).getPersonNo();
            String entity = (String) order.get("entity_no");
            assertThat(members.find(entity, person)).as("付款当场不写会员库").isEmpty();

            drain();
            MbrMember m = members.find(entity, person).orElseThrow();
            assertThat(m.getOrderCount()).isEqualTo(1);
            assertThat(m.getTotalSpentAmount()).isEqualTo(((Number) order.get("pay_amount")).longValue());

            String afterSale = call(post("/mp/order/" + order.get("store_order_no") + "/after-sale")
                    .content("{\"type\":\"REFUND_ONLY\",\"reason\":\"QUALITY\"}"), token).path("afterSaleNo").asString();
            // 没备货的单申请即退；支付侧退款到账由这里代答
            String execution = new RefundExecutions(db).text(afterSale, "execution_no");
            executions.cashReady(execution);
            refunds.apply(new RefundDispatchResult(execution, "FPR-MOE",
                    DispatchStatus.SUCCEEDED, null, false, System.currentTimeMillis()));
            drain();
            assertThat(db.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?", String.class,
                    order.get("store_order_no"))).as("前置：已退完").isEqualTo("REFUNDED");
            m = members.find(entity, person).orElseThrow();
            assertThat(m.getOrderCount()).isZero();
            assertThat(m.getTotalSpentAmount()).isZero();
        } finally {
            db.update("UPDATE prd_store_sku SET sellable_qty=? WHERE store_no='' AND sku_no=?", stock, SKU);
        }
    }

    // ------------------------------------------------------------------ 帮手

    private static StoreOrderPaid paid(Buyer b, String order, String caller, long amount, long at) {
        return new StoreOrderPaid(order, null, caller, b.entity(), STORE, amount, "OFFLINE", b.user(), "CNY", at);
    }

    private static StoreOrderRefunded refunded(Buyer b, String order, String caller, String refund, long amount,
            long total, boolean full, long paidAmount, long at) {
        return new StoreOrderRefunded(order, null, caller, b.entity(), STORE, refund, amount, total, full, b.user(),
                "CNY", paidAmount, at);
    }

    private Buyer buyer() {
        String phone = "1371500" + (++seq);
        String user = "U-MOE-" + seq;
        String person = people.resolveOrCreateByPhone(phone).getPersonNo();
        people.bindOnLogin(user, phone);
        return new Buyer("M-MOE-" + seq, person, user);
    }

    private MbrMember member(Buyer b) {
        return members.find(b.entity(), b.person()).orElseThrow();
    }

    private MbrMemberStore store(Buyer b) {
        String memberNo = member(b).getMemberNo();
        return DataScopeContext.executeWithoutScope(() -> stores.selectOne(Wrappers.<MbrMemberStore>lambdaQuery()
                .eq(MbrMemberStore::getMemberNo, memberNo).eq(MbrMemberStore::getStoreNo, STORE)));
    }

    private void assertSpend(Buyer b, int orders, long spent) {
        assertThat(member(b).getOrderCount()).isEqualTo(orders);
        assertThat(member(b).getTotalSpentAmount()).isEqualTo(spent);
        assertThat(store(b).getOrderCount()).isEqualTo(orders);
        assertThat(store(b).getTotalSpentAmount()).isEqualTo(spent);
    }

    private void deliver(DomainEvent event) {
        var row = new SysOutbox();
        row.setEventType(event.eventType());
        row.setPayload(json.writeValueAsString(event));
        consumer.consume(row);
    }

    private void drain() {
        for (int i = 0; i < 50 && dispatcher.pendingCount() > 0; i++) {
            dispatcher.dispatchPending();
        }
    }

    private JsonNode call(MockHttpServletRequestBuilder request, String token) throws Exception {
        String body = mvc().perform(request.header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse().getContentAsString();
        JsonNode r = json.readTree(body);
        assertThat(r.path("code").asInt(-1)).as(body).isZero();
        return r.path("data");
    }

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }
}
