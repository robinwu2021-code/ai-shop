package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.paybridge.LateCollectionReturnJob;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.spi.trade.StoredValueTenderPort;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.payment.OnlinePaymentService;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.shop.trade.service.IndustryTransactionRecoveryService;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.function.Consumer;

/**
 * 店员先收部分现金、顾客又要在线上付全额（零售-先收部分现金再线上付全额.md）：顾客扫码下先付单，店员与顾客都走真接口。
 * 收过部分就只能到柜台付；关线上付款的同时顾客刚好付成的，多出的自动原路退。
 */
@TestPropertySource(properties = "shop.order.online-pay.unified=true")
class FoodPrepayPartialCashNativeIT extends FoodPayFlowNativeSupport {
    private static final long CASH = 4000;

    @Autowired private OfflinePaymentMapper payments;
    @Autowired private OnlinePaymentService online;
    @Autowired private IndustryTransactionRecoveryService recovery;
    @Autowired private CollectionAttempts attempts;
    @Autowired private StoredValueTenderPort storedValue;

    @Override String payPolicy() { return "PREPAY"; }

    @Test
    @DisplayName("★★★ 店员先收部分现金：顾客不能在线上付，付款方式也标成不可用；剩下的在柜台收齐，照常进厨房")
    void cashFirstThenOnlyTheCounterTakesTheRest() throws Exception {
        var order = customerPlace();
        assertThat(cash(order, CASH)).isZero();
        var settlement = settle(order);
        assertThat(settlement.path("payMethods").size()).as(settlement.toString()).isZero();
        // 餐饮看到没有可用的付款方式就拒，还没有告诉顾客「请到柜台付款」，由餐饮插件补
        assertThat(tryPay(settlement, order)).isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED.code());
        assertThat(onlineState(order)).isNull();

        assertThat(cash(order, due(order) - CASH)).isZero();
        acceptPaid(order.placed().path("batchNo").asString(), storeOrder(order));
        assertThat(received(order)).containsExactly(tuple("OFFLINE", CASH, null),
                tuple("OFFLINE", due(order) - CASH, null));
    }

    @Test
    @DisplayName("★★★ 付款页先打开：店员收部分现金时关掉它，顾客再点付款也拿不到付款参数")
    void partialCashClosesThePageTheCustomerOpened() throws Exception {
        var order = customerPlace();
        var settlement = settle(order);
        String key = host.key();
        assertThat(pay(settlement, order.buyer(), key).path("payment").path("payParams").size()).isPositive();
        assertThat(cash(order, CASH)).isZero();
        assertThat(onlineState(order)).isEqualTo("CLOSED");

        var again = pay(settlement, order.buyer(), key);
        assertThat(again.path("payment").path("payParams").size()).as(again.toString()).isZero();
        assertThat(onlineState(order)).isEqualTo("CLOSED");
        assertThat(cash(order, due(order) - CASH)).isZero();
        acceptPaid(order.placed().path("batchNo").asString(), storeOrder(order));
    }

    @Test
    @DisplayName("★★★ 关不掉（顾客正在付）：部分现金不收，顾客照常付完，不多收")
    void partialCashWaitsWhileTheCustomerIsPaying() throws Exception {
        var order = customerPlace();
        pay(settle(order), order.buyer());
        doReturn(new PaymentPort.PaymentHandle(null, "PO", "AWAITING_PAYMENT")).when(nearPay)
                .closePayment(any(), eq(root(order)), any(), any());
        assertThat(cash(order, CASH)).isEqualTo(ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS.code());

        customerPaid(order);
        assertThat(received(order)).containsExactly(tuple("ONLINE", due(order), null));
        acceptPaid(order.placed().path("batchNo").asString(), storeOrder(order));
    }

    @Test
    @DisplayName("★★★ 说是关掉了、顾客却刚好付成：照常进厨房，多收的 4000 标异常、自动原路退，可退金额只有应付")
    void whatStillGetsPaidTwiceGoesBack() throws Exception {
        var order = customerPlace();
        pay(settle(order), order.buyer());
        assertThat(cash(order, CASH)).isZero();
        customerPaid(order);

        acceptPaid(order.placed().path("batchNo").asString(), storeOrder(order));
        assertThat(received(order)).containsExactly(tuple("OFFLINE", CASH, null),
                tuple("ONLINE", due(order), "AMOUNT_MISMATCH"));
        assertThat(refundable(order)).isEqualTo(due(order));
        returnLateMoney();
        returnLateMoney();
        assertThat(sql.queryForList("SELECT -amount_minor FROM ord_payment WHERE store_order_no=? AND purpose='REFUND'"
                + " AND note='RETURN' AND deleted=0", Long.class, storeOrder(order))).containsExactly(CASH);
        assertThat(refundable(order)).isEqualTo(due(order));
    }

    @Test
    @DisplayName("★★★ 线上已付成、商城还不知道：店员收现金、出收款码、扣储值都拒，订单当场转成线上已付，只有一笔钱")
    void nothingIsTakenOnceTheCustomerHasPaidOnline() throws Exception {
        for (long part : new long[] {0, CASH}) {
            var order = customerPlace();
            pay(settle(order), order.buyer());
            nearPay.markPaid(root(order));
            assertThat(storeOrderStatus(storeOrder(order))).as("商城还不知道").isEqualTo("WAIT_PAY");

            assertThat(cash(order, part == 0 ? due(order) : part))
                    .isEqualTo(ErrorCode.STORE_ORDER_STATE_INVALID.code());
            assertThat(received(order)).containsExactly(tuple("ONLINE", due(order), null));
            acceptPaid(order.placed().path("batchNo").asString(), storeOrder(order));
        }
        refusedOncePaidOnline(order -> attempts.begin("M0001", STORE, storeOrder(order), "QR",
                "SOC" + storeOrder(order), due(order), "TWD", Instant.now().plusSeconds(600), "native"));
        refusedOncePaidOnline(order -> storedValue.open(new StoredValueTenderPort.OpenCmd("M0001", STORE,
                storeOrder(order), due(order), "TWD", "SV" + storeOrder(order), "sha", "native", 5)));
    }

    private void refusedOncePaidOnline(Consumer<CustomerOrder> collect) throws Exception {
        var order = customerPlace();
        pay(settle(order), order.buyer());
        nearPay.markPaid(root(order));
        assertThatThrownBy(() -> collect.accept(order)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.STORE_ORDER_STATE_INVALID));
        assertThat(received(order)).containsExactly(tuple("ONLINE", due(order), null));
    }

    @Test
    @DisplayName("★★ 付款页打开了、还没付：店员照样收得齐现金，付款页随后关掉")
    void anUnpaidPageDoesNotStopTheCounter() throws Exception {
        var order = customerPlace();
        pay(settle(order), order.buyer());
        assertThat(cash(order, due(order))).isZero();
        assertThat(received(order)).containsExactly(tuple("OFFLINE", due(order), null));
        acceptPaid(order.placed().path("batchNo").asString(), storeOrder(order));
    }

    @Test
    @DisplayName("★★★ 收现金时问不到支付服务，只好照收：线上其实已付成，后来自己查到的，也记晚到并自动退全额")
    void aPaymentFoundByAskingGoesBackLikeAPushedOne() throws Exception {
        for (boolean customerReturns : new boolean[] {true, false}) {
            var order = customerPlace();
            var settlement = settle(order);
            pay(settlement, order.buyer());
            nearPay.markPaid(root(order));
            payDown(true);
            assertThat(cash(order, due(order))).isZero();
            payDown(false);

            // 顾客回到付款页，或后台的付款恢复任务，都会去问支付服务
            for (int again = 0; again < 2; again++) {
                long now = System.currentTimeMillis() + again * 600_000L;
                if (customerReturns) assertThat(askedByCustomer(settlement, order)).isZero();
                else assertThat(recovery.recoverDue(now, 200).failed()).isZero();
            }
            assertThat(received(order)).containsExactly(tuple("OFFLINE", due(order), null),
                    tuple("ONLINE", due(order), "LATE"));
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_payment_resolution WHERE pay_no=?", Integer.class,
                    root(order))).as("不留没人能处理的人工单").isZero();
            assertThat(refundable(order)).isEqualTo(due(order));

            returnLateMoney();
            returnLateMoney();
            assertThat(sql.queryForList("SELECT -amount_minor FROM ord_payment WHERE store_order_no=? AND"
                    + " purpose='REFUND' AND note='RETURN' AND deleted=0", Long.class, storeOrder(order)))
                    .containsExactly(due(order));
            acceptPaid(order.placed().path("batchNo").asString(), storeOrder(order));
        }
    }

    @Test
    @DisplayName("★★ 顾客点付款与店员收部分现金同时到：收进了现金就没有还开着的线上付款")
    void payingAndCollectingAtOnceNeverLeaveBothOpen() throws Exception {
        for (int round = 0; round < 3; round++) {
            var order = customerPlace();
            var settlement = settle(order);
            var go = new CyclicBarrier(2);
            var staffTakes = CompletableFuture.supplyAsync(() -> together(go, () -> cash(order, CASH)));
            var customerPays = CompletableFuture.supplyAsync(() -> together(go, () -> tryPay(settlement, order)));
            int cash = staffTakes.join(), paid = customerPays.join();
            assertThat(cash).isIn(0, ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS.code());
            String state = onlineState(order);
            assertThat(cash == 0).as("现金 %s、付款 %s、线上 %s：只会有一边成", cash, paid, state)
                    .isEqualTo(state == null || "CLOSED".equals(state));
        }
    }

    private interface Call { int run() throws Exception; }

    private static int together(CyclicBarrier go, Call call) {
        try {
            go.await();
            return call.run();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** 店员记一笔现金，回业务码 */
    private int cash(CustomerOrder order, long minor) throws Exception {
        return host.request("POST", "/biz/payment/offline-records", Map.of("amountMinor", minor, "currency", "TWD",
                "method", "CASH", "orderNo", storeOrder(order)), staff, host.key()).path("code").asInt();
    }

    /** 顾客点付款，回业务码 */
    private int tryPay(JsonNode settlement, CustomerOrder order) throws Exception {
        return host.request("POST", "/mp/x/food/settlements/" + settlement.path("settlementNo").asString() + ":pay",
                Map.of("version", settlement.path("version").asLong(), "confirmationDigest",
                        settlement.path("confirmationDigest").asString(), "payChannel", "LINEPAY"),
                order.buyer().token(), host.key()).path("code").asInt();
    }

    private void customerPaid(CustomerOrder order) throws Exception {
        nearPay.markPaid(root(order));
        assertThat(nearPay.paid(root(order)).amountMinor()).as("线上收的是全额").isEqualTo(due(order));
        assertThat(host.ok("GET", "/mp/order/" + root(order) + "/pay-result", null, order.buyer().token())
                .path("status").asString()).isEqualTo("PAID");
    }

    /** 问 near-pay 付没付的那一步连不上 */
    private void payDown(boolean down) {
        if (down) doThrow(new ServiceCallException(CallOutcome.TIMEOUT, "PAY", 0, "down")).when(nearPay).query(any());
        else doCallRealMethod().when(nearPay).query(any());
    }

    /** 顾客回到付款页查一次，回业务码 */
    private int askedByCustomer(JsonNode settlement, CustomerOrder order) throws Exception {
        return host.request("GET", "/mp/x/food/settlements/" + settlement.path("settlementNo").asString(), null,
                order.buyer().token(), null).path("code").asInt();
    }

    private void returnLateMoney() {
        var job = new LateCollectionReturnJob(payments, settlements, refunds, Clock.systemUTC());
        job.setOnline(online);
        job.run(null);
    }

    private long refundable(CustomerOrder order) throws Exception {
        return host.ok("POST", "/biz/store-orders/refunds/preview", Map.of("storeOrderNo", storeOrder(order)), staff)
                .path("refundableMinor").asLong();
    }

    private List<Tuple> received(CustomerOrder order) {
        return sql.query("SELECT source, amount_minor, exception_reason FROM ord_payment WHERE store_order_no=?"
                + " AND purpose='PAY' AND deleted=0 ORDER BY id",
                (r, i) -> tuple(r.getString(1), r.getLong(2), r.getString(3)), storeOrder(order));
    }

    private String onlineState(CustomerOrder order) {
        return sql.queryForObject("SELECT payment_state FROM ord_industry_order_source WHERE order_no=?", String.class,
                root(order));
    }

    private static long due(CustomerOrder order) {
        return order.placed().path("amountMinor").asLong();
    }

    private static String root(CustomerOrder order) {
        return order.placed().path("orderNo").asString();
    }

    private static String storeOrder(CustomerOrder order) {
        return order.placed().path("subOrderNo").asString();
    }
}
