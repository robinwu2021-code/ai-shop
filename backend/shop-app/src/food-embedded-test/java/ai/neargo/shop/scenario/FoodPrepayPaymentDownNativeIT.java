package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobStatus;
import ai.neargo.job.api.TriggerType;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.service.DiningTransactionRecoveryService;
import ai.neargo.shop.merchant.paymerchant.CollectingMerchants;
import ai.neargo.shop.paybridge.LateCollectionReturnJob;
import ai.neargo.shop.paybridge.impl.OrderPaymentResultServiceImpl;
import ai.neargo.shop.spi.pay.CollectionStatusPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.spi.trade.IndustryCheckoutPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/**
 * 支付服务连不上时的先付单（用户 2026-12-25 定）：店员代下照常建单、收现金付清；顾客自己下照旧被挡。
 * 断线时建的单与平时建的单，防重复收款的结果要一样，所以同一段流程两种单各走一遍再比。
 */
@TestPropertySource(properties = "shop.order.online-pay.unified=true")
class FoodPrepayPaymentDownNativeIT extends FoodPayFlowNativeSupport {
    private static final long PART = 4000;

    @MockitoSpyBean private CollectingMerchants accounts;
    @MockitoBean private CollectionStatusPort codes;
    @Autowired private CollectionAttempts attempts;
    @Autowired private IndustryCheckoutPort checkout;
    @Autowired private DiningTransactionRecoveryService recovery;

    @Override String payPolicy() { return "PREPAY"; }

    @Test
    @DisplayName("★★★ 支付连不上：店员代下先付单照常建成，分两次收现金付清、进厨房；付清后通知支付关单不成也不影响")
    void staffOrderIsPlacedAndPaidInCash() throws Exception {
        payDown(true);
        doThrow(down()).when(nearPay).closePayment(any(), any(), any());
        doThrow(down()).when(nearPay).closePayment(any(), any(), any(), any());
        var order = staffOrder();
        assertThat(cash(order, PART)).isZero();
        assertThat(cash(order, due(order) - PART)).isZero();
        acceptPaid(order.placed().path("batchNo").asString(), storeOrder(order));
        assertThat(received(order)).containsExactly(tuple("OFFLINE", PART, null),
                tuple("OFFLINE", due(order) - PART, null));
        payDown(false);
    }

    @Test
    @DisplayName("★★★ 支付连不上：顾客自己下单照旧被挡，一张单都没建；支付恢复后能下")
    void customerOrderIsStillRefused() throws Exception {
        String orders = "SELECT COUNT(*) FROM ord_pay_group";
        long before = tradeSql().queryForObject(orders, Long.class);
        payDown(true);
        assertThatThrownBy(this::customerPlace).isInstanceOf(AssertionError.class)
                .hasMessageContaining("/mp/x/food/batch/place").hasMessageContaining("\"code\":10500");
        assertThat(tradeSql().queryForObject(orders, Long.class)).isEqualTo(before);
        payDown(false);
        assertThat(storeOrderStatus(storeOrder(customerPlace()))).isEqualTo("WAIT_PAY");
    }

    /** 一段收款走完留下的东西：店员那笔现金的回码、线上付款的状态、收到的钱、净收、订单状态 */
    record Outcome(int cash, String online, List<Tuple> received, long net, String status) { }

    @Test
    @DisplayName("★★★ 店员代下的单顾客开不了线上付款，所以不会和现金各收一次；现金照收")
    void aStaffOrderIsNeverPayableOnline() throws Exception {
        var outcome = sameEitherWay(order -> {
            var source = sql.queryForMap("SELECT source_type, source_no, source_version, quote_no"
                    + " FROM ord_industry_order_source WHERE order_no=?", root(order));
            var pay = new IndustryCheckoutPort.PayCommand(new IndustryOrderPort.Identity("MAIN", "M0001", STORE,
                    order.buyer().userNo(), order.buyer().userNo()), root(order),
                    (String) source.get("quote_no"), new PricingSourceRef("FOOD", (String) source.get("source_type"),
                    (String) source.get("source_no"), ((Number) source.get("source_version")).longValue(), null, null),
                    order.digest(), "LINEPAY");
            assertThatThrownBy(() -> checkout.pay(pay)).isInstanceOfSatisfying(BizException.class,
                    e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
            return cash(order, due(order));
        });
        assertThat(outcome.cash()).isZero();
        assertThat(outcome.online()).isNull();
        assertThat(outcome.net()).isEqualTo(2 * dishPriceMinor());
        assertThat(outcome.status()).isEqualTo("WAIT_FULFILL");
    }

    @Test
    @DisplayName("★★★ 顾客自己下的单、打开过线上付款，店员一次收齐：照收；顾客之后又付成的那笔自动全退，只退一次")
    void fullCashThenTheLateOnlinePaymentGoesBack() throws Exception {
        var outcome = outcome(customerPlace(), order -> {
            openPage(order);
            int code = cash(order, due(order));
            customerPaid(order);
            returnLateMoney();
            returnLateMoney();
            return code;
        });
        assertThat(outcome.cash()).isZero();
        assertThat(outcome.received()).hasSize(2);
        assertThat(outcome.net()).as("只留应付的").isEqualTo(2 * dishPriceMinor());
    }

    @Test
    @DisplayName("★★★ 同上，但支付平台没有推送、只靠餐饮补查问到：一样自动全退、只退一次，不留人工单，补查不会每轮失败")
    void theLatePaymentFoundByRecoveryGoesBackToo() throws Exception {
        var order = customerPlace();
        openPage(order);
        assertThat(cash(order, due(order))).isZero();
        assertThat(nearPay.markPaid(root(order))).isNotNull();
        // 一定要在线上付成之后领到：等定时任务的话，有时在付成之前就查完了，测不到这一步
        for (int round = 0; round < 2; round++) recoverNow(order);
        assertThat(received(order)).extracting(t -> t.toList().get(2)).as("只记一次晚到")
                .containsExactlyInAnyOrder(null, "LATE");
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_payment_resolution WHERE pay_no=?", Long.class,
                root(order))).as("不留人工单").isZero();
        returnLateMoney();
        returnLateMoney();
        verify(nearPay, times(1).description("真的退成一次，第二轮不再退")).requestRefund(
                argThat(refund -> PaymentPort.PAY_GROUP.equals(refund.bizType()) && refund.amountMinor() == due(order)));
        recoverNow(order);
        assertThat(net(order)).as("只留应付的").isEqualTo(due(order));
        assertThat(storeOrderStatus(storeOrder(order))).isEqualTo("WAIT_FULFILL");
    }

    @Test
    @DisplayName("★★★ 店员的收款码撤掉了、现金收齐后那笔又付成：记成重复付款，进店里的待办等人确认，不自动退")
    void aPaymentOnARevokedStaffCodeWaitsForTheStore() throws Exception {
        var order = staffOrder();
        String attempt = staffCode(order);
        doReturn(true).when(codes).voidOne(any(), any(), any());
        assertThat(cash(order, due(order))).isZero();
        String payment = "PO" + attempt;
        assertThat(settlements.attachCollection(new PaidCollection(payment, STORE, storeOrder(order), "TWD", due(order),
                "LINEPAY"))).isTrue();
        assertThat(received(order)).extracting(t -> t.toList().get(2))
                .containsExactlyInAnyOrder(null, "DUPLICATE");
        returnLateMoney();
        assertThat(net(order)).as("没人确认就不退").isEqualTo(2 * due(order));
        assertThat(host.ok("GET", "/biz/store-orders/abnormal-payments", null, staff).toString())
                .as("店里的待办看得到").contains(payment);
    }

    @Test
    @DisplayName("★★★ 店员出的收款码还开着、又撤不掉：现金一分不收")
    void cashIsRefusedWhileTheStaffCodeCannotBeRevoked() throws Exception {
        var outcome = sameEitherWay(order -> {
            staffCode(order);
            doReturn(false).when(codes).voidOne(any(), any(), any());
            return cash(order, due(order));
        });
        assertThat(outcome.cash()).isEqualTo(ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS.code());
        assertThat(outcome.received()).isEmpty();
        assertThat(outcome.status()).isEqualTo("WAIT_PAY");
    }

    private interface Collecting { int take(CustomerOrder order) throws Exception; }

    /** 平时建的单、断线时建的单各收一遍，留下的必须一样；收款时支付都已恢复 */
    private Outcome sameEitherWay(Collecting collecting) throws Exception {
        var usual = outcome(staffOrder(), collecting);
        payDown(true);
        var placedWhileDown = staffOrder();
        payDown(false);
        assertThat(outcome(placedWhileDown, collecting)).isEqualTo(usual);
        return usual;
    }

    private Outcome outcome(CustomerOrder order, Collecting collecting) throws Exception {
        int cash = collecting.take(order);
        return new Outcome(cash, sql.queryForObject("SELECT payment_state FROM ord_industry_order_source"
                + " WHERE order_no=?", String.class, root(order)), received(order),
                net(order), storeOrderStatus(storeOrder(order)));
    }

    /** 问 near-pay 要收款账户的那一步连不上；商城自己不存 */
    private void payDown(boolean down) {
        if (down) doThrow(down()).when(accounts).all(any());
        else doCallRealMethod().when(accounts).all(any());
    }

    private static ServiceCallException down() {
        return new ServiceCallException(CallOutcome.TIMEOUT, "PAY", 0, "down");
    }

    /** 店员替有会员号的顾客下 */
    private CustomerOrder staffOrder() throws Exception {
        var buyer = buyer();
        var body = quoted(staffCart(Map.of()), Map.of("buyerNo", buyer.userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        var placed = host.post("/biz/x/food/batch/place", body, staff, host.key());
        return new CustomerOrder(placed, (String) body.get("confirmationDigest"), buyer);
    }

    private void openPage(CustomerOrder order) throws Exception {
        assertThat(pay(settle(order), order.buyer()).path("payment").path("payParams").size()).isPositive();
    }

    /** 店员出一个收款码，回这次的单号 */
    private String staffCode(CustomerOrder order) {
        String attempt = "SOC" + host.key().replace("-", "").substring(0, 28);
        var expires = Instant.now().plusSeconds(600);
        attempts.begin("M0001", STORE, storeOrder(order), "QR", attempt, due(order), "TWD", expires, "native");
        attempts.created(attempt, "PO" + attempt, expires);
        return attempt;
    }

    /** 马上补查这张单的结帐，不等租约；没有一笔补查失败 */
    private void recoverNow(CustomerOrder order) {
        assertThat(sql.update("UPDATE fnb_settlement SET next_recovery_at=NULL WHERE core_cashier_ref=?",
                root(order))).isOne();
        assertThat(recovery.recoverDue(100).failed()).as("补查失败的笔数").isZero();
    }

    private long net(CustomerOrder order) {
        return sql.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM ord_payment WHERE store_order_no=?"
                + " AND deleted=0", Long.class, storeOrder(order));
    }

    /** 店员记一笔现金，回业务码 */
    private int cash(CustomerOrder order, long minor) throws Exception {
        return host.request("POST", "/biz/payment/offline-records", Map.of("amountMinor", minor, "currency", "TWD",
                "method", "CASH", "orderNo", storeOrder(order)), staff, host.key()).path("code").asInt();
    }

    /** 渠道收到了钱，near-pay 推过来；推送入口只在接了独立支付服务时才装，这里照它原样建一个 */
    private void customerPaid(CustomerOrder order) {
        assertThat(nearPay.markPaid(root(order))).isNotNull();
        String payment = nearPay.outTradeNo(root(order)).orElseThrow();
        String pushed = json.writeValueAsString(Map.of("eventType", "PAYMENT_SUCCEEDED",
                "eventId", "PAYMENT_SUCCEEDED|" + payment + "|2", "payOrderNo", payment, "outOrderNo", root(order),
                "bizType", PaymentPort.PAY_GROUP, "currency", "TWD", "amountMinor", due(order),
                "paidMinor", due(order)));
        var results = context.getAutowireCapableBeanFactory().createBean(OrderPaymentResultServiceImpl.class);
        assertThat(results.receive(pushed).status()).isEqualTo("APPLIED");
    }

    private void returnLateMoney() {
        var job = context.getBeansOfType(LateCollectionReturnJob.class).values().stream().findFirst()
                .orElseGet(() -> context.getAutowireCapableBeanFactory().createBean(LateCollectionReturnJob.class));
        assertThat(job.run(new JobInvocation("pay-down", TriggerType.MANUAL, LocalDate.now(ZoneOffset.UTC),
                Map.of())).status()).isEqualTo(JobStatus.SUCCESS);
    }

    private List<Tuple> received(CustomerOrder order) {
        return sql.query("SELECT source, amount_minor, exception_reason FROM ord_payment WHERE store_order_no=?"
                + " AND purpose='PAY' AND deleted=0 ORDER BY id",
                (r, i) -> tuple(r.getString(1), r.getLong(2), r.getString(3)), storeOrder(order));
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
