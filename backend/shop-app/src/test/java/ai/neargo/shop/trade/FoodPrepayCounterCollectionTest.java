package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.DomainEvent;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.paybridge.impl.OrderPaymentResultServiceImpl;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Actor;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Closing;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Receipt;
import ai.neargo.shop.spi.trade.OrderEvents;
import ai.neargo.shop.spi.trade.OrderRepairPort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.trade.dto.MerchantOrderFullVO;
import ai.neargo.shop.trade.dto.OrderVO;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.policy.CurrentBuyerPolicy;
import ai.neargo.shop.trade.service.MerchantOrderService;
import ai.neargo.shop.trade.service.OrderPageQueryService;
import ai.neargo.shop.trade.service.OrderService;
import ai.neargo.shop.trade.service.PlatformOrderService;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * 餐饮点餐 M9 步骤 7c：店员当面收餐饮先付单的款 —— 收齐时合并支付单一起标已付（P7），门店订单进待履约、发 StoreOrderPaid；
 * 之后超时关单不再关它。关单先赢则后到的钱记晚到；有收款在进行中的单这一轮不关。
 */
@SpringBootTest
@ActiveProfiles("test")
class FoodPrepayCounterCollectionTest {

    @Autowired private StoreOrderSettlementService settlements;
    @Autowired private OrderService orders;
    @Autowired private MerchantOrderService merchantOrders;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private IndustryOrderPort industry;
    @Autowired private TradeMappers.OrderMapper orderRows;
    @Autowired private IndustryStoreOrderPort industryStoreOrders;
    @Autowired private PlatformOrderService platformOrders;
    @Autowired private StoreOrderService storeOrders;
    @Autowired private OrderPageQueryService pages;
    @MockitoSpyBean private OutboxEventBus events;
    @MockitoSpyBean private MerchantScopeFactsPort ownerScopes;
    @MockitoSpyBean private CurrentBuyerPolicy buyer;
    /** 活动事实查询用 MySQL 的 JSON_VALUE，H2 跑不了；这里没有活动，替身回 null */
    @MockitoBean private PosActivitySaleMapper posFacts;

    @Test
    @DisplayName("当面收齐：合并支付单 PAID（当面收款标记）、门店订单待履约、发 StoreOrderPaid(caller=FOOD)；到点不再关")
    void counterCollectionPaysThePayGroup() {
        var o = foodPrepay(1000);
        pay(o.so(), 400);
        assertThat(group(o.pg())).isEqualTo("WAIT_PAY");
        pay(o.so(), 600);

        assertThat(group(o.pg())).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT pay_trade_no FROM ord_pay_group WHERE pay_group_no = ?", String.class,
                o.pg())).isEqualTo("COUNTER:" + o.so());
        assertThat(sub(o.so())).isEqualTo("WAIT_FULFILL");
        verify(events).publish(argThat((DomainEvent d) -> d instanceof OrderEvents.StoreOrderPaid e
                && e.storeOrderNo().equals(o.so()) && "FOOD".equals(e.caller())));
        var closing = closing(o);
        assertThat(closing.action()).isEqualTo(Closing.PAID);
        assertThat(closing.receipts()).extracting(Receipt::amountMinor).containsExactly(400L, 600L);
        assertThat(closing.actor()).as("没有收款尝试就说不出是谁收的，不拿别人顶替").isNull();

        orders.closeUnpaid(o.pg(), "支付超时");
        assertThat(group(o.pg())).isEqualTo("PAID");
        assertThat(sub(o.so())).isEqualTo("WAIT_FULFILL");
    }

    @Test
    @DisplayName("自取单当面收齐才发取餐码：6 位数字；收了一部分没有码，已有的码不换，堂食单不发")
    void counterCollectedPickupGetsItsCode() {
        var o = foodPrepay(1000);
        jdbc.update("UPDATE ord_store_order SET fulfillment='STORE_PICKUP' WHERE store_order_no=?", o.so());
        pay(o.so(), 400);
        assertThat(code(o)).isNull();
        pay(o.so(), 600);
        assertThat(code(o)).matches("[0-9]{6}");

        var coded = foodPrepay(1000);
        String own = "9" + coded.so().replaceAll("[^0-9]", "0").substring(0, 5);
        jdbc.update("UPDATE ord_store_order SET fulfillment='STORE_PICKUP', verify_code=? WHERE store_order_no=?", own,
                coded.so());
        pay(coded.so(), 1000);
        assertThat(code(coded)).isEqualTo(own);

        var dineIn = foodPrepay(1000);
        pay(dineIn.so(), 1000);
        assertThat(code(dineIn)).isNull();
    }

    @Test
    @DisplayName("★★★ 商家详情：应付等于这张单的应收（含服务费）；当面分两笔收的，每笔都有方式、金额，收一半时也看得到")
    void merchantDetailShowsTheFeeAndEveryCounterReceipt() {
        var o = foodPrepay(1100);
        // 菜 1000、服务费 100：应收在 pay_amount 上，fee_minor 不进商品小计
        jdbc.update("UPDATE ord_store_order SET goods_amount=1000, fee_minor=100 WHERE store_order_no=?", o.so());
        assertThat(detail(o).payments()).isEmpty();
        assertThat(detail(o).order().amount().payableMinor()).isEqualTo(1100);

        pay(o.so(), 400, "TWQR", "SHOW_QR");
        assertThat(detail(o).payments()).singleElement().satisfies(p -> {
            assertThat(p.amountMinor()).isEqualTo(400);
            assertThat(p.paymentMethod()).isEqualTo("TWQR");
            assertThat(p.payEntry()).isEqualTo("SHOW_QR");
        });
        pay(o.so(), 700, "LINE_PAY", "SCAN_CUSTOMER");
        var paid = detail(o);
        assertThat(paid.payments()).extracting(p -> p.paymentMethod() + "|" + p.payEntry() + "|" + p.amountMinor())
                .containsExactlyInAnyOrder("TWQR|SHOW_QR|400", "LINE_PAY|SCAN_CUSTOMER|700");
        assertThat(paid.receipts()).hasSize(2);
        assertThat(paid.order().amount().payableMinor()).isEqualTo(1100);
    }

    @Test
    @DisplayName("★★★ 顾客端的列表、详情、付款页，运营端的查单：应付都含服务费，等于实际要收的；币种照单上的")
    void customerAndPlatformSeeTheSameDue() {
        var o = foodPrepay(1100);
        jdbc.update("UPDATE ord_store_order SET goods_amount=1000, fee_minor=100, currency='TWD' WHERE store_order_no=?",
                o.so());
        jdbc.update("UPDATE ord_pay_group SET goods_amount=1000, currency='TWD' WHERE pay_group_no=?", o.pg());
        doReturn("U-FP").when(buyer).requireCurrentBuyer();
        assertThat(orders.detail(o.so(), null).amount()).isEqualTo(DUE);
        var paying = orders.detail(o.pg(), null);
        assertThat(paying.amount()).as("付款页").isEqualTo(DUE);
        assertThat(paying.subOrders()).extracting(OrderVO::amount).containsExactly(DUE);
        assertThat(orders.list(null, null, 1, 50).records()).filteredOn(v -> o.so().equals(v.orderNo()))
                .extracting(OrderVO::amount).containsExactly(DUE);
        assertThat(platformOrders.search(null, 1, 50).records()).filteredOn(v -> o.so().equals(v.orderNo()))
                .extracting(v -> v.amount().payableMinor(), v -> v.amount().currency()).containsExactly(tuple(1100L, "TWD"));
        assertThat(merchantOrders.opsList(null, "FPE", null, null, null, 1, 100).records())
                .filteredOn(v -> o.so().equals(v.orderNo())).as("运营端订单查询")
                .extracting(v -> v.payAmount(), v -> v.currency()).containsExactly(tuple(1100L, "TWD"));
        assertThat(merchantOrders.opsDetail(o.so()).currency()).isEqualTo("TWD");
        assertThat(merchantOrders.siblings(o.pg())).extracting(v -> v.currency()).containsExactly("TWD");
    }

    /** 商品 1000、服务费 100，还没付 */
    private static final OrderVO.Amount DUE = new OrderVO.Amount(1000, 0, 0, 1100, 0, 0, 0, 0, "TWD");

    @Test
    @DisplayName("★★ 门店订单详情：先付单没有开票品名时显示菜名；仍算待补开票资料")
    void storeOrderLinesFallBackToTheDishName() {
        var o = foodPrepay(1000);
        dish(o);
        var view = storeOrders.get(new StoreOrderService.Scope("FPE", "FPS", "STAFF", false, false), o.so());
        assertThat(view.lines()).singleElement().satisfies(l -> {
            assertThat(l.name()).isEqualTo("牛肉麵");
            assertThat(l.frozen()).isFalse();
        });
    }

    @Test
    @DisplayName("★★ 运营端两张详情：应付含服务费、有菜名；门店订单页每笔当面收款都有方式")
    void bothOpsDetailsShowTheFeeTheDishAndHowItWasPaid() {
        var o = foodPrepay(1100);
        jdbc.update("UPDATE ord_store_order SET goods_amount=1000, fee_minor=100, order_channel='STORE'"
                + " WHERE store_order_no=?", o.so());
        dish(o);
        pay(o.so(), 400, "TWQR", "SHOW_QR");
        pay(o.so(), 700, "LINE_PAY", "SCAN_CUSTOMER");

        var searched = merchantOrders.opsDetail(o.so());
        assertThat(searched.payAmount()).isEqualTo(1100);
        assertThat(searched.items()).extracting(i -> i.title()).containsExactly("牛肉麵");

        var shown = pages.opsDetail(o.so());
        assertThat(shown.order().order().payAmount()).isEqualTo(1100);
        assertThat(shown.order().order().paymentMethods()).containsExactlyInAnyOrder("TWQR", "LINE_PAY");
        assertThat(shown.items()).extracting(i -> i.title()).containsExactly("牛肉麵");
        assertThat(shown.payments()).extracting(p -> p.method() + "|" + p.entry() + "|" + p.amountMinor())
                .containsExactly("TWQR|SHOW_QR|400", "LINE_PAY|SCAN_CUSTOMER|700");
    }

    private void dish(Order o) {
        jdbc.update("INSERT INTO ord_item (tenant_no, pay_group_no, store_order_no, line_no, goods_no,"
                + " sku_no, title, price, qty, amount, created_at, updated_at) VALUES ('MAIN', ?, ?, ?, 'G1',"
                + " 'SKU1', '牛肉麵', 1000, 1, 1000, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", o.pg(), o.so(), "L" + o.so());
    }

    private MerchantOrderFullVO detail(Order o) {
        return merchantOrders.full("FPE", "FPS", o.so());
    }

    private void pay(String so, long minor, String method, String entry) {
        String p = "PO" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        assertThat(settlements.attachCollection(new PaidCollection(p, "FPS", so, "CNY", minor, "LINEPAY", method, entry)))
                .isTrue();
    }

    private String code(Order o) {
        return jdbc.queryForObject("SELECT verify_code FROM ord_store_order WHERE store_order_no = ?", String.class,
                o.so());
    }

    @Test
    @DisplayName("关单先赢：门店订单已取消，随后当面到的钱记晚到 LATE，合并支付单仍是已关")
    void closeFirstMakesTheCollectionLate() {
        var o = foodPrepay(1000);
        orders.closeUnpaid(o.pg(), "支付超时");
        String p = pay(o.so(), 1000);
        assertThat(group(o.pg())).isEqualTo("CLOSED");
        assertThat(sub(o.so())).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT exception_reason FROM ord_payment WHERE pay_order_no = ?", String.class,
                p)).isEqualTo("LATE");
        var closing = closing(o);
        assertThat(closing.action()).isEqualTo(Closing.CANCELLED);
        assertThat(closing.actor()).isEqualTo(new Actor(Actor.SYSTEM, null));
        assertThat(closing.receipts()).isEmpty();
        verify(events, never()).publish(argThat((DomainEvent d) -> d instanceof OrderEvents.StoreOrderPaid e
                && e.storeOrderNo().equals(o.so())));
    }

    @Test
    @DisplayName("有收款在进行中（码已出、终端在收）：这一轮不关")
    void openCollectionAttemptHoldsTheClose() {
        var o = foodPrepay(1000);
        openAttempt(o);
        orders.closeUnpaid(o.pg(), "支付超时");
        assertThat(group(o.pg())).isEqualTo("WAIT_PAY");
        assertThat(sub(o.so())).isEqualTo("WAIT_PAY");
    }

    @Test
    @DisplayName("★★★ 平台代取消：已当面收了部分款、或有收款在进行中，都拒绝，单和钱原样不动；没收过款的照常取消")
    void platformCancelIsRefusedWhileTheCounterIsCollecting() {
        var partial = foodPrepay(1000);
        pay(partial.so(), 400);
        assertCancelRefused(partial);

        var open = foodPrepay(1000);
        openAttempt(open);
        assertCancelRefused(open);

        var untouched = foodPrepay(1000);
        orders.cancelByPlatform(untouched.pg(), "顾客来电", "OP1");
        assertThat(group(untouched.pg())).isEqualTo("CANCELLED");
        assertThat(sub(untouched.so())).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("★★★ 会员线上付与店员收现金同时到：先到的算数；店员抢先时线上那笔记晚到、等自动退回，不会两笔都算收款")
    void onlineAndCounterPaymentsArrivingTogetherAreNotBothKept() {
        var o = foodPrepay(1000);
        var paid = new SettlePort.PaymentReceipt("PAY-" + o.pg(), o.pg(), "U-FP", "LINEPAY", "T-" + o.pg(), 1000L,
                "CNY", "SUCCESS", null, "PO-" + o.pg());
        var settle = mock(SettlePort.class);
        when(settle.successPayment(o.pg())).thenReturn(paid);
        // 线上付款已读到「待付」、正要确认时，店员那笔先收齐
        var repair = mock(OrderRepairPort.class);
        doAnswer(call -> pay(o.so(), 1000)).when(repair).markPaid(eq(o.pg()), any(), any());
        var results = new OrderPaymentResultServiceImpl(orderRows, settle, repair);
        results.useStoreOrderCollections(null, settlements);

        String fact = """
                {"eventId":"PAYMENT_SUCCEEDED|PO-%1$s|2","eventType":"PAYMENT_SUCCEEDED","bizType":"PAY_GROUP",\
                "payOrderNo":"PO-%1$s","outOrderNo":"%1$s","paidMinor":1000,"currency":"CNY"}""".formatted(o.pg());
        assertThat(results.receive(fact).status()).isEqualTo("APPLIED");
        assertThat(results.receive(fact).status()).as("再推一次不会多记").isEqualTo("IGNORED");

        assertThat(group(o.pg())).isEqualTo("PAID");
        assertThat(jdbc.queryForList("SELECT exception_reason FROM ord_payment WHERE pay_order_no = ?", String.class,
                "PO-" + o.pg())).as("线上那笔").containsExactly("LATE");
        assertThat(settlements.paidMinor("FPE", "FPS", o.so(), "CNY")).isEqualTo(1000);
    }

    @Test
    @DisplayName("★★★ 会员取消与店员收款同时到：只有一边成；取消了钱记晚到，收成了就不许取消")
    void theCustomerCancellingWhileTheCounterCollectsNeverDoesBoth() throws Exception {
        doReturn("U-FP").when(buyer).requireCurrentBuyer();
        for (int round = 0; round < 6; round++) {
            var o = foodPrepay(1000);
            var go = new CyclicBarrier(2);
            var cancelled = CompletableFuture.supplyAsync(() -> {
                // 取消完要按顾客的身份回读这张单
                signedInAsTheMember();
                try {
                    await(go);
                    orders.cancel(o.pg(), "不想要了");
                    return true;
                } catch (BizException refused) {
                    return false;
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            var collected = CompletableFuture.supplyAsync(() -> {
                await(go);
                return pay(o.so(), 1000);
            });
            String payment = collected.get(30, TimeUnit.SECONDS);
            boolean closed = cancelled.get(30, TimeUnit.SECONDS);

            assertThat(group(o.pg())).isEqualTo(closed ? "CANCELLED" : "PAID");
            assertThat(sub(o.so())).isEqualTo(closed ? "CANCELLED" : "WAIT_FULFILL");
            assertThat(jdbc.queryForObject("SELECT exception_reason FROM ord_payment WHERE pay_order_no = ?",
                    String.class, payment)).isEqualTo(closed ? "LATE" : null);
        }
    }

    @Test
    @DisplayName("★★★ 店员代下、记在会员名下的先付单：付款页只有一种不可用的「到店付款」并说明原因；直接调付款接口也拒绝，不开支付单")
    void aPrepaidOrderTakenByStaffIsPaidAtTheCounter() {
        signedInAsTheMember();
        doReturn("U-FP").when(buyer).requireCurrentBuyer();
        var o = foodPrepay(1000);
        source(o, "FOOD", "PREPAY", "U-FP", "P-1");

        for (String no : List.of(o.pg(), o.so())) {
            var shown = orders.payMethods(no);
            assertThat(shown.configured()).as("端上据此把按钮置灰").isTrue();
            assertThat(shown.methods()).singleElement().satisfies(m -> {
                assertThat(m.available()).isFalse();
                assertThat(m.unavailableReason()).contains("柜台");
            });
            assertThatThrownBy(() -> orders.pay(no, "LINEPAY")).isInstanceOfSatisfying(BizException.class,
                    e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.ORDER_PAY_AT_COUNTER));
        }
        assertThat(jdbc.queryForObject("SELECT payment_state FROM ord_industry_order_source WHERE order_no=?",
                String.class, o.pg())).as("没有开付款").isNull();
        pay(o.so(), 1000);
        assertThat(group(o.pg())).isEqualTo("PAID");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"顾客自己下的餐饮单,FOOD,PREPAY,", "美业单,BEAUTY,PREPAY,", "后付点菜单,FOOD,POSTPAY,P-1"})
    @DisplayName("★★ 别的行业单：付款页与付款接口都和以前一样")
    void otherIndustryOrdersKeepTheirOwnCheckout(String what, String system, String mode, String party) {
        signedInAsTheMember();
        doReturn("U-FP").when(buyer).requireCurrentBuyer();
        var o = foodPrepay(1000);
        var plain = orders.payMethods(o.pg());
        source(o, system, mode, "U-FP", party);
        assertThat(orders.payMethods(o.pg())).isEqualTo(plain);
        assertThatThrownBy(() -> orders.pay(o.pg(), "LINEPAY")).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
    }

    @Test
    @DisplayName("★★ 没有行业来源的零售单：不会被说成要到柜台付")
    void aRetailOrderIsNotSentToTheCounter() {
        signedInAsTheMember();
        doReturn("U-FP").when(buyer).requireCurrentBuyer();
        var o = foodPrepay(1000);
        jdbc.update("UPDATE ord_pay_group SET caller='RETAIL' WHERE pay_group_no=?", o.pg());
        jdbc.update("UPDATE ord_store_order SET caller='RETAIL' WHERE store_order_no=?", o.so());
        assertThat(orders.payMethods(o.pg()).methods()).extracting(m -> m.methodCode()).doesNotContain("COUNTER");
        try {
            assertThat(orders.pay(o.pg(), null).orderNo()).isEqualTo(o.pg());
        } catch (BizException other) {
            assertThat(other.errorCode()).isNotIn(ErrorCode.ORDER_PAY_AT_COUNTER, ErrorCode.PRICING_OWNER_UNSUPPORTED);
        }
    }

    private static void signedInAsTheMember() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                LoginUser.consumer("U-FP", "會員"), null, List.of()));
    }

    @AfterEach
    void signedOut() {
        SecurityContextHolder.clearContext();
    }

    /** 行业来源那一行；{@code party} 为空是顾客自己下的 */
    private void source(Order o, String system, String mode, String buyerNo, String party) {
        jdbc.update("INSERT INTO ord_industry_order_source (tenant_no, order_no, sub_order_no, entity_no, store_no,"
                + " buyer_no, actor_no, party_no, source_system, source_type, source_no, source_version, source_hash,"
                + " quote_no, confirmation_digest, request_hash, order_mode, status, allocations_json, created_at,"
                + " updated_at) VALUES ('MAIN', ?, ?, 'FPE', 'FPS', ?, 'STAFF', ?, ?, 'CART', ?, 1, ?, 'PQ', ?, ?, ?,"
                + " 'BOUND', '{\"allocations\":[]}', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                o.pg(), o.so(), buyerNo, party, system, "C" + o.so(), "a".repeat(64), "b".repeat(64), "c".repeat(64),
                mode);
    }

    private static void await(CyclicBarrier go) {
        try {
            go.await(20, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void assertCancelRefused(Order o) {
        assertThatThrownBy(() -> orders.cancelByPlatform(o.pg(), "顾客来电", "OP1"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.STORE_ORDER_COLLECTION_PENDING));
        assertThat(group(o.pg())).isEqualTo("WAIT_PAY");
        assertThat(sub(o.so())).isEqualTo("WAIT_PAY");
    }

    @Test
    @DisplayName("店员撤代客开的未付单：按门店归属关单；顾客口径要求操作人就是顾客，别的门店读不到")
    void staffCancelsTheirUnpaidOrderAsTheStore() {
        var o = foodPrepay(1000);
        jdbc.update("INSERT INTO ord_industry_order_source (tenant_no, order_no, sub_order_no, entity_no, store_no,"
                + " buyer_no, actor_no, source_system, source_type, source_no, source_version, source_hash, quote_no,"
                + " confirmation_digest, request_hash, order_mode, status, allocations_json, created_at, updated_at)"
                + " VALUES ('MAIN', ?, ?, 'FPE', 'FPS', 'U-FP', 'STAFF', 'FOOD', 'CART', ?, 1, ?, 'PQ', ?, ?, 'PREPAY',"
                + " 'BOUND', '{\"allocations\":[]}', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                o.pg(), o.so(), "C" + o.so(), "a".repeat(64), "b".repeat(64), "c".repeat(64));
        doReturn(true).when(ownerScopes).entityActive("MAIN", "FPE");
        doReturn(true).when(ownerScopes).storesOwned(eq("MAIN"), eq("FPE"), any());

        assertThatThrownBy(() -> industry.cancelUnpaid(
                new IndustryOrderPort.Identity("MAIN", "FPE", "FPS", "U-FP", "STAFF"), o.pg(), "店员取消"))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> industry.cancelUnpaidForStore(
                new Scope("MAIN", "FPE", "OTHER"), "STAFF", o.pg(), "店员取消")).isInstanceOf(BizException.class);
        assertThat(group(o.pg())).isEqualTo("WAIT_PAY");

        var closed = industry.cancelUnpaidForStore(new Scope("MAIN", "FPE", "FPS"), "STAFF", o.pg(), "店员取消");

        assertThat(closed.status()).isEqualTo("CLOSED");
        assertThat(group(o.pg())).isEqualTo("CLOSED");
        assertThat(sub(o.so())).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForMap("SELECT operator_type, operator_no, label FROM ord_status_log"
                + " WHERE sub_order_no = ? AND event = 'CANCEL'", o.so()))
                .containsEntry("operator_type", "MERCHANT").containsEntry("operator_no", "STAFF")
                .containsEntry("label", "店员取消");
        assertThat(closing(o).actor()).isEqualTo(new Actor(Actor.STAFF, "STAFF"));
        verify(events).publish(argThat((DomainEvent d) -> d instanceof OrderEvents.StoreOrderCancelled e
                && o.so().equals(e.storeOrderNo()) && "CANCEL".equals(e.event())));
    }

    @Test
    @DisplayName("从通用订单入口取消先付单：店员取消的记店员，平台代取消的记系统")
    void theGenericCancelRemembersWhoCancelled() {
        var byStaff = foodPrepay(1000);
        orders.cancelByMerchant(byStaff.pg(), "客人不要了", "STAFF");
        assertThat(sub(byStaff.so())).isEqualTo("CANCELLED");
        assertThat(closing(byStaff).actor()).isEqualTo(new Actor(Actor.STAFF, "STAFF"));

        var byPlatform = foodPrepay(1000);
        orders.cancelByPlatform(byPlatform.pg(), "顾客来电", "OP1");
        assertThat(closing(byPlatform).actor()).isEqualTo(new Actor(Actor.SYSTEM, null));
    }

    @Test
    @DisplayName("先付单不走线上单的「确认当面收款」：一直是待付款，当面收的都记在收款行上")
    void aPrepaidOrderIsNotConfirmedAsPaidAtTheCounter() {
        var o = foodPrepay(1000);
        assertThatThrownBy(() -> DataScopeContext.executeWithoutScope(
                () -> merchantOrders.confirmOfflinePay("FPE", "FPS", o.so(), "STAFF", "CASH")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.ORDER_STATE_ILLEGAL));
        assertThat(sub(o.so())).isEqualTo("WAIT_PAY");
    }

    @Test
    @DisplayName("后付点菜单不走当面收款：入帐挂不上")
    void postpayBatchIsNotCounterCollectable() {
        var o = order(1000, "DINE_BATCH");
        String p = "PO" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        assertThat(settlements.attachCollection(new PaidCollection(p, "FPS", o.so(), "CNY", 1000, "LINEPAY"))).isFalse();
        assertThat(group(o.pg())).isEqualTo("WAIT_PAY");
        verify(events, never()).publish(any(OrderEvents.StoreOrderPaid.class));
    }

    private Closing closing(Order o) {
        return industryStoreOrders.closings("FPE", "FPS", List.of(o.so())).getFirst();
    }

    record Order(String pg, String so) { }

    /** 一笔还没了结的出码收款 */
    private void openAttempt(Order o) {
        jdbc.update("INSERT INTO ord_terminal_payment (tenant_no, attempt_no, entity_no, store_no, pay_group_no,"
                + " store_order_no, entry, present_as, amount_minor, currency, status, idem_key, request_sha256, expire_at)"
                + " VALUES ('MAIN', ?, 'FPE', 'FPS', ?, ?, 'QR', 'QR', 1000, 'CNY', 'PENDING', ?, ?, ?)",
                "TPA" + o.so(), o.pg(), o.so(), "K" + o.so(), "0".repeat(64),
                java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(600)));
    }

    private String pay(String so, long minor) {
        String p = "PO" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        assertThat(settlements.attachCollection(new PaidCollection(p, "FPS", so, "CNY", minor, "LINEPAY"))).isTrue();
        return p;
    }

    private String group(String pg) {
        return jdbc.queryForObject("SELECT status FROM ord_pay_group WHERE pay_group_no = ?", String.class, pg);
    }

    private String sub(String so) {
        return jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no = ?", String.class, so);
    }

    private Order foodPrepay(long amount) {
        return order(amount, "NORMAL");
    }

    /** 行业端口建的餐饮单：合并支付单待在线付（有截止）、一张门店订单 */
    private Order order(long amount, String kind) {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String g = "PG" + id;
        String so = "SO" + id;
        jdbc.update("INSERT INTO ord_pay_group (pay_group_no, tenant_no, entity_no, store_no, user_no, status, currency,"
                + " pay_amount, goods_amount, admission_kind, customer_kind, caller, identity_revision, pay_deadline_at,"
                + " client_order_no, created_at, updated_at) VALUES (?, 'MAIN', 'FPE', 'FPS', 'U-FP', 'WAIT_PAY', 'CNY',"
                + " ?, ?, 'LEGACY_FUNDED', 'USER', 'FOOD', 1, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                g, amount, amount, System.currentTimeMillis() + 600_000L, "C" + id);
        jdbc.update("INSERT INTO ord_store_order (store_order_no, pay_group_no, tenant_no, entity_no, store_no, user_no,"
                + " status, fulfillment, pay_amount, goods_amount, freight_amount, admission_kind, customer_kind, caller,"
                + " order_kind, identity_revision, inventory_lifecycle_version, order_channel, currency, created_at,"
                + " updated_at) VALUES (?, ?, 'MAIN', 'FPE', 'FPS', 'U-FP', 'WAIT_PAY', 'DINE_IN', ?, ?, 0,"
                + " 'LEGACY_FUNDED', 'USER', 'FOOD', ?, 1, 2, 'ONLINE', 'CNY', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                so, g, amount, amount, kind);
        return new Order(g, so);
    }
}
