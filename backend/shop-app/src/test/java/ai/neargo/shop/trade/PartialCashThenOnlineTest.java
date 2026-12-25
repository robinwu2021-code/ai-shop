package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.paybridge.LateCollectionReturnJob;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.support.FakeNearPay;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.payment.OnlinePaymentService;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.OrderService;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreOrderSplitService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * 店员先收部分现金、顾客又在线上付全额（零售-先收部分现金再线上付全额.md）。行业先付单：店员收部分款前先关掉线上付款，
 * 还是同时付到的，线上那笔标成多收、自动退多出的。零售线上单还在等线上付款时，不收带它订单号的现金。
 * 美业走付款链接，多收早就会标出来。餐饮先付单的整条链在 {@code FoodPrepayPartialCashNativeIT}。
 */
@EnabledIfEnvironmentVariable(named = "SHOP_TEST_DB", matches = "(?i)mysql")
@SpringBootTest
@ActiveProfiles("test")
class PartialCashThenOnlineTest {
    private static final String ENTITY = "M0001";
    private static final long DUE = 1000;

    @Autowired private OfflineRecordService cash;
    @Autowired private OrderService orders;
    @Autowired private StoreOrderSettlementService settlements;
    @Autowired private OfflinePaymentMapper payments;
    @Autowired private OnlinePaymentService online;
    @Autowired private StoreOrderSplitService splits;
    @Autowired private CollectionAttempts attempts;
    @Autowired private StoreOrderRefundService refunds;
    @MockitoSpyBean private FakeNearPay nearPay;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MarketPort markets;
    @Autowired private MerchantQueryPort merchants;

    private String store;
    private String currency;

    record Order(String pg, String so, boolean industry) { }

    @BeforeEach
    void aStore() {
        store = jdbc.queryForList("SELECT store_no FROM mch_store WHERE entity_no=? ORDER BY id", String.class, ENTITY)
                .getFirst();
        currency = markets.find(merchants.marketOf(ENTITY)).orElseThrow().currency();
    }

    @ParameterizedTest(name = "付款页先打开 = {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("★★★ 零售线上单还在等线上付款：拒收带它订单号的现金，顾客照常付全额；付清之后又能记参考")
    void cashIsRefusedWhileARetailOrderAwaitsOnlinePayment(boolean pageOpenFirst) {
        var o = order("RETAIL");
        if (pageOpenFirst) openOnline(o);
        assertStateInvalid(() -> record(o, 400));
        assertThat(received(o)).as("一笔都不留").isEmpty();

        payOnline(o);
        assertThat(status(o)).isEqualTo("WAIT_FULFILL");
        record(o, 200);

        assertThat(received(o)).containsExactly(tuple("ONLINE", DUE, null), tuple("OFFLINE", 200L, null));
    }

    @Test
    @DisplayName("★★★ 约好当面付的零售线上单：现金照收、单不动，仍由「确认线下收款」推成已付")
    void cashIsKeptForARetailOrderPaidInPerson() {
        var o = order("RETAIL");
        jdbc.update("UPDATE ord_pay_group SET status='WAIT_OFFLINE_PAY' WHERE pay_group_no=?", o.pg());
        record(o, DUE);
        assertThat(received(o)).containsExactly(tuple("OFFLINE", DUE, null));
        assertThat(jdbc.queryForObject("SELECT status FROM ord_pay_group WHERE pay_group_no=?", String.class, o.pg()))
                .isEqualTo("WAIT_OFFLINE_PAY");
    }

    @Test
    @DisplayName("★★ 对照：美业先付单的付款链接先开、店员又收了现金，顾客再付全额 —— 标成多收，只退多出的 400")
    void aBeautyOrderPaidThroughItsLinkIsFlagged() {
        var o = order("BEAUTY");
        record(o, 400);
        assertThatThrownBy(() -> record(o, 700)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.STORE_ORDER_PAYMENT_OVER_DUE));
        String link = "PO" + o.so();
        assertThat(settlements.attachCollection(new PaidCollection(link, store, o.so(), currency, DUE, "LINEPAY")))
                .isTrue();

        assertThat(received(o)).containsExactly(tuple("OFFLINE", 400L, null),
                tuple("STORE_COLLECT", DUE, "AMOUNT_MISMATCH"));
        assertThat(payments.abnormalDue(o.so())).isEqualTo(400);
    }

    @Test
    @DisplayName("★★★ 顾客的付款页开着，店员收部分现金：先关掉线上付款再收；关不掉就不收，一次收齐照收")
    void partialCashClosesTheOpenOnlinePayment() {
        var o = order("FOOD");
        onlineState(o, "READY");
        doThrow(BizException.of(ErrorCode.PAY_CHANNEL_UNAVAILABLE)).when(nearPay)
                .closePayment(any(), eq(o.pg()), any(), any());
        assertCollectionInProgress(() -> record(o, 400));
        assertThat(received(o)).as("没收进来").isEmpty();
        assertThat(onlineState(o)).isEqualTo("READY");

        doReturn(new PaymentPort.PaymentHandle(null, "PO", "SUCCEEDED")).when(nearPay)
                .closePayment(any(), eq(o.pg()), any(), any());
        assertCollectionInProgress(() -> record(o, 400));

        doReturn(new PaymentPort.PaymentHandle(null, "PO", "CLOSED")).when(nearPay)
                .closePayment(any(), eq(o.pg()), any(), any());
        record(o, 400);
        assertThat(onlineState(o)).isEqualTo("CLOSED");
        assertThat(received(o)).containsExactly(tuple("OFFLINE", 400L, null));
    }

    @Test
    @DisplayName("★★★ 分开付：出第一份的收款码之前，也先关掉顾客打开着的线上付款")
    void aShareCodeClosesTheOpenOnlinePayment() {
        var o = order("FOOD");
        onlineState(o, "UNKNOWN");
        var share = splits.create(new StoreOrderSplitService.Scope(ENTITY, store, "CLERK"),
                new StoreOrderSplitService.CreateCmd(o.so(), "BY_PERSON", 2, null, "分开付")).shares().getFirst();
        doThrow(BizException.of(ErrorCode.PAY_CHANNEL_UNAVAILABLE)).when(nearPay)
                .closePayment(any(), eq(o.pg()), any(), any());
        assertCollectionInProgress(() -> showCode(o, share));
        doReturn(null).when(nearPay).closePayment(any(), eq(o.pg()), any(), any());
        showCode(o, share);
        assertThat(onlineState(o)).isEqualTo("CLOSED");
    }

    @Test
    @DisplayName("★★★ 关之前顾客刚好付成：线上那笔标成多收，只退多出的 400，再跑、再推都不会多退")
    void whatWasOverpaidOnlineGoesBackOnce() {
        var o = order("FOOD");
        record(o, 400);
        payOnline(o);

        assertThat(status(o)).isEqualTo("WAIT_FULFILL");
        assertThat(received(o)).containsExactly(tuple("OFFLINE", 400L, null), tuple("ONLINE", DUE, "AMOUNT_MISMATCH"));
        String payOrder = nearPay.paid(o.pg()).outTradeNo();
        returnOverpaid();
        returnOverpaid();
        assertThat(paidBack(o)).containsExactly(tuple(-400L, "RETURN"));
        verify(nearPay, times(1)).requestRefund(
                argThat(c -> payOrder.equals(c.payOrderNo()) && c.amountMinor() == 400));
        assertThat(jdbc.queryForObject("SELECT refunded_minor FROM ord_store_order WHERE store_order_no=?", Long.class,
                o.so())).as("退还多收不算订单退款").isZero();
    }

    @Test
    @DisplayName("★★ near-pay 的退款通知先到：认出是退还多收，任务不再退第二次")
    void theRefundEventMayComeFirst() {
        var o = order("FOOD");
        record(o, 400);
        payOnline(o);
        String payOrder = nearPay.paid(o.pg()).outTradeNo();
        assertThat(settlements.recordOnlineRefund(payOrder, "RF-EVENT" + o.so(), 400, LocalDateTime.now(), null))
                .isTrue();
        returnOverpaid();
        assertThat(paidBack(o)).containsExactly(tuple(-400L, "RETURN"));
    }

    @Test
    @DisplayName("★★★ 多收的退回之后整单退款：只退应付的 1000，现金 400、线上 600，退完是已退款")
    void refundingTheWholeOrderLeavesOutWhatWasOverpaid() {
        jdbc.execute("ALTER TABLE ord_refund_obligation MODIFY payload_json MEDIUMTEXT NULL");
        var o = order("FOOD");
        record(o, 400);
        payOnline(o);
        var manager = new StoreOrderRefundService.Scope(ENTITY, store, "BOSS", true, true);
        assertThat(refunds.preview(manager, o.so(), null).refundableMinor()).as("还没退回时也不算进可退").isEqualTo(DUE);
        returnOverpaid();
        assertThat(refunds.preview(manager, o.so(), null).refundableMinor()).isEqualTo(DUE);

        var whole = refunds.refund(manager, new StoreOrderRefundService.RefundCmd(o.so(), null, "客人不要了", "K" + o.so()));
        assertThat(whole.amountMinor()).isEqualTo(DUE);
        assertThat(paidBack(o)).containsExactlyInAnyOrder(tuple(-400L, "RETURN"), tuple(-400L, "CASH"),
                tuple(-600L, "REFUND"));
        assertThat(status(o)).isEqualTo("REFUNDED");
    }

    @Test
    @DisplayName("★★ 没有多收的不受影响：只在线上付全额，不标异常、不退")
    void anOrdinaryOnlinePaymentIsLeftAlone() {
        var o = order("FOOD");
        payOnline(o);
        returnOverpaid();
        assertThat(received(o)).containsExactly(tuple("ONLINE", DUE, null));
        assertThat(paidBack(o)).isEmpty();
    }

    private static void assertStateInvalid(ThrowableAssert.ThrowingCallable collect) {
        assertThatThrownBy(collect).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.STORE_ORDER_STATE_INVALID));
    }

    private static void assertCollectionInProgress(ThrowableAssert.ThrowingCallable collect) {
        assertThatThrownBy(collect).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS));
    }

    private void showCode(Order o, StoreOrderSplitService.ShareView share) {
        attempts.begin(ENTITY, store, o.so(), "QR", "SOC" + UUID.randomUUID().toString().substring(0, 12),
                share.dueMinor(), currency, Instant.now().plusSeconds(600), "CLERK", share.shareNo());
    }

    /** 每 5 分钟跑一次的「晚到收款自动退回」，这里直接跑一轮 */
    private void returnOverpaid() {
        var job = new LateCollectionReturnJob(payments, settlements, null, Clock.systemUTC());
        job.setOnline(online);
        job.run(null);
    }

    private List<Tuple> paidBack(Order o) {
        return jdbc.query("SELECT amount_minor, note FROM ord_payment WHERE store_order_no=? AND purpose='REFUND'"
                + " AND deleted=0 ORDER BY id", (r, i) -> tuple(r.getLong(1), r.getString(2)), o.so());
    }

    private String onlineState(Order o) {
        return jdbc.queryForObject("SELECT payment_state FROM ord_industry_order_source WHERE order_no=?", String.class,
                o.pg());
    }

    /** 顾客打开过付款页的行业来源那一行 */
    private void onlineState(Order o, String state) {
        jdbc.update("INSERT INTO ord_industry_order_source (tenant_no, order_no, sub_order_no, entity_no, store_no,"
                + " buyer_no, actor_no, source_system, source_type, source_no, source_version, source_hash, quote_no,"
                + " confirmation_digest, request_hash, order_mode, status, allocations_json, payment_state,"
                + " created_at, updated_at) VALUES ('MAIN', ?, ?, ?, ?, 'U-PC', 'U-PC', 'FOOD', 'CART', ?, 1, ?, 'PQ',"
                + " ?, ?, 'PREPAY', 'BOUND', '{\"allocations\":[]}', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                o.pg(), o.so(), ENTITY, store, "C" + o.so(), "a".repeat(64), "b".repeat(64), "c".repeat(64), state);
    }

    private void record(Order o, long minor) {
        cash.record(new OfflineRecordService.Scope(ENTITY, store, "CLERK"), new OfflineRecordService.RecordCmd(
                UUID.randomUUID().toString(), minor, currency, "CASH", o.so(), null, null, null));
    }

    /** 顾客打开付款页：near-pay 上先有支付单，再开一笔收款 */
    private void openOnline(Order o) {
        assertThat(online.open(o.pg(), store, o.industry(), DUE, currency, "test", null)).isTrue();
        nearPay.open(new SettlePort.PaymentOpen(o.pg(), "U-PC", null, "WECHAT", DUE, "test",
                currency, List.of()));
    }

    private void payOnline(Order o) {
        if (nearPay.outTradeNo(o.pg()).isEmpty()) openOnline(o);
        nearPay.markPaid(o.pg());
        var paid = nearPay.paid(o.pg());
        assertThat(paid.amountMinor()).as("线上付的是全额").isEqualTo(DUE);
        orders.markPaid(o.pg(), paid.payChannel(), paid.tradeNo());
    }

    private String status(Order o) {
        return jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?", String.class, o.so());
    }

    private List<Tuple> received(Order o) {
        return jdbc.query("SELECT source, amount_minor, exception_reason FROM ord_payment WHERE store_order_no=?"
                + " AND purpose='PAY' AND deleted=0 ORDER BY id",
                (r, i) -> tuple(r.getString(1), r.getLong(2), r.getString(3)), o.so());
    }

    /** 顾客自己下的单：合并支付单待在线付，一张门店订单 */
    private Order order(String caller) {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        var o = new Order("PG" + id, "SO" + id, !"RETAIL".equals(caller));
        jdbc.update("INSERT INTO ord_pay_group (pay_group_no, tenant_no, entity_no, store_no, user_no, status, currency,"
                + " pay_amount, goods_amount, admission_kind, customer_kind, caller, identity_revision, pay_deadline_at,"
                + " client_order_no, created_at, updated_at) VALUES (?, 'MAIN', ?, ?, 'U-PC', 'WAIT_PAY', ?,"
                + " ?, ?, 'LEGACY_FUNDED', 'USER', ?, 1, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                o.pg(), ENTITY, store, currency, DUE, DUE, caller, System.currentTimeMillis() + 600_000L, "C" + id);
        jdbc.update("INSERT INTO ord_store_order (store_order_no, pay_group_no, tenant_no, entity_no, store_no, user_no,"
                + " status, fulfillment, pay_amount, goods_amount, freight_amount, admission_kind, customer_kind, caller,"
                + " order_kind, identity_revision, inventory_lifecycle_version, order_channel, currency, created_at,"
                + " updated_at) VALUES (?, ?, 'MAIN', ?, ?, 'U-PC', 'WAIT_PAY', 'STORE_PICKUP', ?, ?, 0,"
                + " 'LEGACY_FUNDED', 'USER', ?, 'NORMAL', 1, 2, 'ONLINE', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                o.so(), o.pg(), ENTITY, store, DUE, DUE, caller, currency);
        return o;
    }
}
