package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.paybridge.RemoteOrderPaidReconcileJob;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.trade.OpenOrderPort;
import ai.neargo.shop.spi.trade.OrderRepairPort;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.service.MerchantOrderService;
import ai.neargo.shop.trade.service.OrderService;
import ai.neargo.shop.trade.service.impl.PurchaseLimitGuard;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

/** 先吃后付的点菜单不混进普通订单：待办、异常、顾客列表、限购、在途、补单（零售-先吃后付点菜单改查询 §5–§10）。 */
@SpringBootTest
@ActiveProfiles("test")
class DineBatchOrderQueriesFlowTest {

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private OtpStore otp;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MerchantOrderService merchantOrders;
    @Autowired private OpenOrderPort openOrders;
    @Autowired private PurchaseLimitGuard limits;
    @Autowired private OrderService orders;
    @Autowired private TradeMappers.OrderMapper payGroups;
    @Autowired @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) private PlatformTransactionManager trade;

    private final String run = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    private final String entity = "M" + run;
    private final String store = "ST" + run;
    private final String goods = "G" + run;

    /** 测试库的老迁移链还留着「到店单不得带买家」，正式交易库（V1__trade_baseline）没有这条 */
    @BeforeEach
    void billsMayCarryTheirBuyer() {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.table_constraints WHERE LOWER(table_schema) IN (LOWER(DATABASE()),'public')"
                + " AND LOWER(constraint_name)='ck_counter_sub_party'", Integer.class) > 0)
            jdbc.execute("ALTER TABLE ord_store_order DROP CONSTRAINT ck_counter_sub_party");
    }

    @Test
    @DisplayName("★★★ 商家待办：点菜单付没付都不算待发货，快递单照算；按店合计一致")
    void merchantTodoSkipsDineBatches() {
        batch("U", "UNPAID", 1);
        batch("U", "PAID", 1);
        order("U", "WAIT_FULFILL", "EXPRESS");
        assertThat(merchantOrders.todo(entity, List.of(store), List.of()).toShip()).isEqualTo(1);
        assertThat(merchantOrders.todoByStore(entity, List.of(store)).get(store).toShip()).isEqualTo(1);
    }

    @Test
    @DisplayName("★★★ 运营异常队列：放久了的点菜单不报卡住，放久了的快递单照报")
    void exceptionsSkipDineBatches() {
        String batch = batch("U", "UNPAID", 1);
        String express = order("U", "WAIT_FULFILL", "EXPRESS");
        jdbc.update("UPDATE ord_store_order SET created_at=?, updated_at=? WHERE store_no=?",
                LocalDateTime.now().minusDays(20), LocalDateTime.now().minusDays(20), store);
        assertThat(DataScopeContext.executeWithoutScope(() -> merchantOrders.exceptions()))
                .extracting(e -> e.order().orderNo()).contains(express).doesNotContain(batch);
    }

    @Test
    @DisplayName("★★★ 顾客列表：结帐单记着他就只列结帐单，能打开；没记着的照列点菜单；别人看不到这张结帐单")
    void customerSeesTheBillInsteadOfItsBatches() throws Exception {
        var me = buyer("13107230001");
        var other = buyer("13107230002");
        String mine = batch(me.no(), "PAID", 2);
        String second = batch(me.no(), "PAID", 1);
        String theirs = batch(other.no(), "PAID", 1);
        String bill = bill(me.no(), "PAID", mine, second, theirs);
        String walkIn = batch(me.no(), "PAID", 1);
        bill(null, "PAID", walkIn);
        String open = batch(me.no(), "UNPAID", 1);
        String unpaidBill = bill(me.no(), "UNPAID", open);
        String express = order(me.no(), "WAIT_FULFILL", "EXPRESS");
        String retail = order(me.no(), "COMPLETED", "DINE_IN");
        jdbc.update("UPDATE ord_store_order SET pay_group_no=NULL, customer_kind='WALK_IN',"
                + " admission_kind='STORE_SALE' WHERE store_order_no=?", retail);

        var page = get(me, "/mp/order?page=1&size=50").path("data");
        assertThat(numbers(page)).containsExactlyInAnyOrder(bill, walkIn, open, express);
        assertThat(page.path("total").asInt()).isEqualTo(4);
        var first = get(me, "/mp/order?page=1&size=3").path("data");
        assertThat(first.path("records").size()).isEqualTo(3);
        assertThat(first.path("total").asInt()).isEqualTo(4);
        var row = StreamSupport.stream(page.path("records").spliterator(), false)
                .filter(r -> bill.equals(r.path("orderNo").asString())).findFirst().orElseThrow();
        assertThat(row.path("status").asString()).isEqualTo("COMPLETED");
        assertThat(row.path("amount").path("paidMinor").asLong()).as(row.toString()).isEqualTo(4000);

        assertThat(get(me, "/mp/order/" + bill).path("data").path("items").size()).isEqualTo(3);
        assertThat(get(me, "/mp/order/" + mine).path("code").asInt()).as("旧链接仍能打开").isZero();
        assertThat(get(me, "/mp/order/" + unpaidBill).path("code").asInt()).isEqualTo(10404);
        assertThat(get(other, "/mp/order/" + bill).path("code").asInt()).isEqualTo(10404);
        assertThat(numbers(get(other, "/mp/order?page=1&size=50").path("data"))).containsExactly(theirs);
    }

    @Test
    @DisplayName("★★★ 限购：同一道菜在点菜单和结帐单上只算一次，三条查询结果一致；没记着买家的算点菜单")
    void purchaseLimitCountsEachDishOnce() throws Exception {
        var me = buyer("13107230003");
        String billed = batch(me.no(), "PAID", 2);
        bill(me.no(), "PAID", billed);
        assertBought(me.no(), 2);

        bill(null, "PAID", batch(me.no(), "PAID", 3));
        assertBought(me.no(), 5);

        batch(me.no(), "UNPAID", 1);
        order(me.no(), "WAIT_FULFILL", "EXPRESS");
        assertBought(me.no(), 7);

        String refunded = bill(me.no(), "REFUNDED", batch(me.no(), "PAID", 4));
        jdbc.update("UPDATE ord_store_order SET status='REFUNDED' WHERE store_order_no=?", refunded);
        assertBought(me.no(), 7);
    }

    @Test
    @DisplayName("★★★ 在途：没付的点菜单挡注销，付清、作废的不挡；普通单照挡")
    void onlyUnconcludedBatchesAreOpen() {
        String user = "U" + run;
        batch(user, "PAID", 1);
        batch(user, "CANCELLED", 1);
        assertThat(openOrders.hasOpenOrders(user)).isFalse();
        assertThat(openOrders.countOpenByStore(store)).isZero();
        batch(user, "UNPAID", 1);
        assertThat(openOrders.hasOpenOrders(user)).isTrue();
        assertThat(openOrders.countOpenByStore(store)).isEqualTo(1);
        order("U2" + run, "WAIT_FULFILL", "EXPRESS");
        assertThat(openOrders.hasOpenOrders("U2" + run)).isTrue();
        assertThat(openOrders.countOpenByStore(store)).isEqualTo(2);
    }

    @Test
    @DisplayName("★★★ 补单：名额不被点菜单占掉，前面那张普通单仍补得上")
    void reconcileJobSpendsItsQuotaOnRealPayments() {
        String express = order("U", "WAIT_PAY", "EXPRESS");
        jdbc.update("UPDATE ord_pay_group SET status='WAIT_PAY', created_at=? WHERE pay_group_no=?",
                LocalDateTime.now(ZoneOffset.UTC).plusHours(1), group(express));
        String batch = batch("U", "UNPAID", 1);
        jdbc.update("UPDATE ord_pay_group SET created_at=? WHERE pay_group_no=?",
                LocalDateTime.now(ZoneOffset.UTC).plusHours(1), group(batch));
        var settle = mock(SettlePort.class);
        var repair = mock(OrderRepairPort.class);
        var receipt = mock(SettlePort.PaymentReceipt.class);
        when(receipt.status()).thenReturn("SUCCESS");
        when(settle.successPayment(any())).thenReturn(receipt);
        var job = new RemoteOrderPaidReconcileJob(payGroups, settle, repair);
        ReflectionTestUtils.setField(job, "lookbackHours", 0);
        ReflectionTestUtils.setField(job, "limit", 1);
        assertThat(job.run(null).detail()).contains("补成已支付 1 笔");
        verify(repair).markPaid(eq(group(express)), any(), any());
        verify(settle, never()).successPayment(group(batch));
    }

    @Test
    @DisplayName("★★ 到点关单：过期的点菜单不关")
    void expiredBatchesAreNotClosed() {
        String batch = batch("U", "UNPAID", 1);
        orders.closeExpiredOrders(1000);
        assertThat(jdbc.queryForObject("SELECT status FROM ord_pay_group WHERE pay_group_no=?", String.class, group(batch)))
                .isEqualTo("WAIT_PAY");
        assertThat(jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?", String.class, batch))
                .isEqualTo("WAIT_FULFILL");
    }

    private void assertBought(String user, int qty) {
        assertThat(limits.boughtQty(user, List.of(goods)).get(goods)).isEqualTo(qty);
        var limit = Map.of(goods, qty + 1);
        limits.requireMeasured(user, Map.of(goods, BigDecimal.ONE), limit);
        assertThatThrownBy(() -> limits.requireMeasured(user, Map.of(goods, BigDecimal.TWO), limit))
                .isInstanceOf(BizException.class);
        var tx = new TransactionTemplate(trade);
        tx.executeWithoutResult(s -> limits.requireForCreate(user, Map.of(goods, 1), limit));
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> limits.requireForCreate(user, Map.of(goods, 2), limit)))
                .isInstanceOf(BizException.class);
    }

    /** 一次点菜，菜 1000 一份 */
    private String batch(String user, String payState, int qty) {
        String no = insert(user, "WAIT_FULFILL", "DINE_IN", payState, group("WAIT_PAY", user));
        jdbc.update("UPDATE ord_store_order SET order_channel='STORE', caller='FOOD', order_kind='DINE_BATCH'"
                + " WHERE store_order_no=?", no);
        jdbc.update("INSERT INTO ord_create_intent(pay_no,user_no,endpoint,idem_key,request_hash,stock_authority,"
                + "stock_needs_json,status,next_attempt_at,created_at,updated_at) VALUES(?,?,?,?,'H','INVENTORY','[]',"
                + "'COMMITTED',0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", group(no), user, "INDUSTRY_ORDER:" + group(no),
                "B-" + no);
        item(no, qty, null);
        return no;
    }

    /** 整桌结帐单：没有合并支付单，选了会员才有买家 */
    private String bill(String user, String payState, String... batches) {
        String no = insert(user, "UNPAID".equals(payState) ? "WAIT_PAY" : "COMPLETED", "DINE_IN", payState, null);
        int total = 0;
        for (String batch : batches) {
            int qty = jdbc.queryForObject("SELECT qty FROM ord_item WHERE store_order_no=?", Integer.class, batch);
            item(no, qty, "B-" + batch);
            total += qty * 1000;
        }
        jdbc.update("UPDATE ord_store_order SET order_channel='STORE', caller='FOOD', customer_kind='WALK_IN',"
                + " admission_kind='STORE_SALE', pay_amount=?, currency='JPY', paid_at=? WHERE store_order_no=?", total,
                "UNPAID".equals(payState) ? null : 1000L, no);
        return no;
    }

    /** 线上单，一件 */
    private String order(String user, String status, String fulfillment) {
        String no = insert(user, status, fulfillment, "PAID", group("PAID", user));
        item(no, 1, null);
        return no;
    }

    private String insert(String user, String status, String fulfillment, String payState, String group) {
        String no = "SO" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        jdbc.update("INSERT INTO ord_store_order(store_order_no,pay_group_no,user_no,entity_no,store_no,status,fulfillment,"
                + "order_channel,pay_state,pay_amount,refunded_minor,goods_amount,freight_amount,client_order_no,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,'ONLINE',?,1000,0,0,0,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                no, group, user, entity, store, status, fulfillment, payState, no);
        return no;
    }

    private String group(String status, String user) {
        String no = "PG" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        jdbc.update("INSERT INTO ord_pay_group (pay_group_no,user_no,status,currency,pay_deadline_at,client_order_no,"
                + "pay_scene,created_at,updated_at) VALUES (?,?,?,'JPY',123,?,'H5',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                no, user, status, no);
        return no;
    }

    private String group(String storeOrderNo) {
        return jdbc.queryForObject("SELECT pay_group_no FROM ord_store_order WHERE store_order_no=?", String.class,
                storeOrderNo);
    }

    private void item(String storeOrderNo, int qty, String sourceBatch) {
        jdbc.update("INSERT INTO ord_item(goods_no,sku_no,pay_group_no,store_order_no,source_batch_no,line_no,title,price,"
                + "qty,amount,created_at,updated_at) VALUES(?,'K','PG',?,?,?,'牛肉面',1000,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                goods, storeOrderNo, sourceBatch, 1 + jdbc.queryForObject(
                        "SELECT COUNT(*) FROM ord_item WHERE store_order_no=?", Integer.class, storeOrderNo), qty, qty * 1000);
    }

    private record Buyer(String no, String token) { }

    private Buyer buyer(String phone) throws Exception {
        String token = TestLogin.consumer(mvc(), json, otp, phone);
        return new Buyer(jdbc.queryForObject("SELECT user_no FROM usr_account WHERE phone=? AND deleted=0", String.class,
                phone), token);
    }

    private JsonNode get(Buyer buyer, String path) throws Exception {
        return json.readTree(mvc().perform(MockMvcRequestBuilders.get(path).header("Authorization", "Bearer " + buyer.token()))
                .andReturn().getResponse().getContentAsString());
    }

    private static List<String> numbers(JsonNode page) {
        return StreamSupport.stream(page.path("records").spliterator(), false).map(r -> r.path("orderNo").asString()).toList();
    }

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }
}
