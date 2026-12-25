package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.numbering.SequenceNumbers;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import ai.neargo.shop.spi.pay.CollectionStatusPort;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.settle.StoreTerminalPaymentPort;
import ai.neargo.shop.spi.settle.StoreTerminalRefundPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.spi.user.UserQueryPort;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.shop.trade.service.MerchantOrderService;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd;
import ai.neargo.shop.trade.service.StoreOrderRefundService.RefundResult;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreOrderSplitService;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import ai.neargo.shop.trade.service.StoreTerminalRefundService;
import ai.neargo.shop.trade.service.impl.OfflineRecordServiceImpl;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 餐饮先付单当面收款后怎么退：订单详情给收银机的 {@code refundRoute}、{@code payEntry} 要与后端实际分到的退法一致，
 * 统一退款与凭授权单的终端退款不管先后都只退一次。支付服务用替身，{@link #returned} 记它每张支付单实际退了多少。
 * 退款收尾的 SQL 是 MySQL 语法，H2 跑不了。
 */
@EnabledIfEnvironmentVariable(named = "SHOP_TEST_DB", matches = "(?i)mysql")
@SpringBootTest
@ActiveProfiles("test")
class FoodPrepayRefundRouteTest {
    private static final String E = "FRR", S = "FRRS";
    private static final StoreOrderRefundService.Scope MANAGER = new StoreOrderRefundService.Scope(E, S, "OP1", true, true);
    /** 没有退款权限、凭店长授权单退的店员 */
    private static final StoreTerminalRefundService.Scope STAFF = new StoreTerminalRefundService.Scope(E, S, "OP2", false);

    @Autowired private StoreOrderSettlementService settlements;
    @Autowired private CollectionAttempts attempts;
    @Autowired private ObjectProvider<CollectionAttempts> attemptBeans;
    @Autowired private StoreTerminalPaymentService terminal;
    @Autowired private StoreTerminalRefundService terminalRefunds;
    @Autowired private StoreOrderRefundService refunds;
    @Autowired private StoreOrderSplitService splits;
    @Autowired private MerchantOrderService orders;
    @Autowired private OfflinePaymentMapper payments;
    @Autowired private SequenceNumbers numbers;
    @Autowired private SubOrderMapper subOrders;
    @Autowired private tools.jackson.databind.ObjectMapper json;
    @Autowired @Qualifier(ai.neargo.shop.common.config.ModuleDataSources.TRADE_TX_MANAGER)
    private PlatformTransactionManager tx;
    @Autowired private JdbcTemplate jdbc;
    /** 活动事实查询用 MySQL 的 JSON_VALUE，H2 跑不了；这里没有活动，替身回 null */
    @MockitoBean private PosActivitySaleMapper posFacts;
    @MockitoBean private StoreTerminalPaymentPort cardMachine;
    @MockitoBean private StoreTerminalRefundPort cardRefunds;
    @MockitoBean private CollectionRefundPort collections;
    @MockitoBean private CollectionStatusPort nearPay;
    @MockitoBean private ManagerGrantPort grants;

    private final Map<String, StoreTerminalPaymentPort.Payment> cards = new ConcurrentHashMap<>();
    /** 退款单号 → 预建的终端退款；刷过原卡的在 {@link #executed} */
    private final Map<String, StoreTerminalRefundPort.Prepare> prepared = new ConcurrentHashMap<>();
    private final Map<String, Boolean> executed = new ConcurrentHashMap<>();
    private final Map<String, Long> returned = new ConcurrentHashMap<>();
    private OfflineRecordService cash;

    @BeforeEach
    void fakes() {
        // 正式交易库这一列可空（现金没有支付单号），单库测试结构还是旧的非空
        jdbc.execute("ALTER TABLE ord_refund_obligation MODIFY payload_json MEDIUMTEXT NULL");
        when(cardMachine.create(any())).thenAnswer(a -> {
            StoreTerminalPaymentPort.Create c = a.getArgument(0);
            return new StoreTerminalPaymentPort.Created(cards.computeIfAbsent(c.attemptNo(),
                    k -> card(k, c.subOrderNo(), "PENDING", c.amountMinor(), 0)), null);
        });
        when(cardMachine.query(any(), any(), any(), any())).thenAnswer(a -> found(a.getArgument(3)));
        when(cardMachine.query(any(), any(), any(), any(), anyBoolean())).thenAnswer(a -> found(a.getArgument(3)));
        when(cardRefunds.prepare(any())).thenAnswer(a -> {
            StoreTerminalRefundPort.Prepare c = a.getArgument(0);
            String no = "RF" + c.outRefundNo();
            prepared.putIfAbsent(no, c);
            return new StoreTerminalRefundPort.Prepared(no, no, "REFUND", true, c.amountMinor(),
                    Instant.now().plusSeconds(1800));
        });
        when(cardRefunds.query(any(), any(), any())).thenAnswer(a -> Optional.of(new StoreTerminalRefundPort.Status(
                a.getArgument(1), executed.containsKey(a.<String>getArgument(1)) ? "SUCCEEDED" : "PREPARED")));
        // 同一个退款号重发只退一次，与 near-pay 一致
        when(collections.refund(eq(S), any(), any(), anyLong(), any(), any())).thenAnswer(a -> {
            if (executed.putIfAbsent(a.getArgument(5), true) == null) {
                returned.merge(a.getArgument(2), a.<Long>getArgument(3), Long::sum);
            }
            return new CollectionRefundPort.Result("CR" + a.getArgument(5), "SUCCEEDED", System.currentTimeMillis());
        });
        when(grants.consume(any(), any(), any(), any(), any(), any()))
                .thenAnswer(a -> new ManagerGrantPort.Approval(a.getArgument(2), "BOSS"));

        var merchants = mock(MerchantQueryPort.class);
        when(merchants.marketOf(E)).thenReturn("TW");
        var markets = mock(MarketPort.class);
        when(markets.find("TW")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("TW", "台灣", "TWD", 2, "Asia/Taipei", 1, true)));
        var service = new OfflineRecordServiceImpl(payments, subOrders, merchants, markets, mock(UserQueryPort.class), tx);
        service.setSequenceNumbers(numbers);
        service.setOwnershipWrites(mock(StoreOwnershipWritePort.class));
        service.setStoreSettlements(settlements);
        service.setCollectionAttempts(attemptBeans);
        ReflectionTestUtils.setField(service, "json", json);
        cash = service;
    }

    @Test
    @DisplayName("★★★ 刷卡收的：详情标终端退；统一退款也交给终端刷原卡，退完再退被拒，钱只回一次")
    void cardGoesBackThroughTheTerminal() {
        String so = prepay(1000);
        String pay = swipe(so, 1000, null);
        assertRoutes(so, "TERMINAL|1000");

        var first = refund(so, null, "K1");
        assertThat(first.legs()).singleElement().satisfies(l -> {
            assertThat(l.kind()).isEqualTo("CARD");
            assertThat(l.outcome()).isEqualTo("TERMINAL_REQUIRED");
        });
        assertThat(returned).as("还没刷原卡").isEmpty();
        // 刷原卡之前又点一次：额度占着
        assertCode(() -> refund(so, null, "K2"), ErrorCode.PAY_REFUND_EXCEEDS);

        tapOriginalCard();
        assertThat(refunds.get(MANAGER, so, first.refundNo()).legs()).extracting(StoreOrderRefundService.Leg::outcome)
                .containsExactly("SUCCEEDED");
        assertRefundedOnce(so, 1000, Map.of(pay, 1000L));
    }

    @Test
    @DisplayName("★★★ 扫码收的：详情标原路退；不经终端，马上退成，再退被拒")
    void codeGoesBackTheSameWay() {
        String so = prepay(1000);
        String pay = scan(so, 1000, null);
        assertRoutes(so, "ORIGINAL|1000");
        assertThat(refund(so, null, "K1").legs()).extracting(StoreOrderRefundService.Leg::kind, StoreOrderRefundService.Leg::outcome)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("COLLECT", "SUCCEEDED"));
        assertRefundedOnce(so, 1000, Map.of(pay, 1000L));
        assertThat(prepared).isEmpty();
        // 已从订单退完，硬走终端退款接口也退不了
        assertCode(() -> byGrant(so, pay, 1000, "G1"), ErrorCode.PAY_ORDER_STATE);
        assertRefundedOnce(so, 1000, Map.of(pay, 1000L));
    }

    @Test
    @DisplayName("★★★ 现金收的：详情标现金退；店员当面退，不碰支付服务，再退被拒")
    void cashIsHandedBack() {
        String so = prepay(1000);
        cash(so, 1000, null);
        assertRoutes(so, "CASH|1000");
        assertThat(refund(so, null, "K1").legs()).extracting(StoreOrderRefundService.Leg::kind, StoreOrderRefundService.Leg::outcome)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("CASH", "CASH_TO_RETURN"));
        assertRefundedOnce(so, 1000, Map.of());
        assertThat(prepared).isEmpty();
    }

    @Test
    @DisplayName("★★★ 现金、扫码、刷卡各收一笔：逐笔标明退法；整单退分回三笔，每笔各退自己收的")
    void mixedPaymentsEachGoBackTheirOwnWay() {
        String so = prepay(1000);
        var shares = splits.create(new StoreOrderSplitService.Scope(E, S, "OP1"),
                new StoreOrderSplitService.CreateCmd(so, "BY_PERSON", 3, null, "各付各的")).shares();
        assertThat(shares).extracting(StoreOrderSplitService.ShareView::dueMinor).containsExactly(400L, 300L, 300L);
        cash(so, 400, shares.get(0).shareNo());
        String code = scan(so, 300, shares.get(1).shareNo());
        String card = swipe(so, 300, shares.get(2).shareNo());
        assertRoutes(so, "CASH|400", "ORIGINAL|300", "TERMINAL|300");

        var whole = refund(so, null, "K1");
        assertThat(whole.amountMinor()).isEqualTo(1000);
        assertThat(whole.legs()).extracting(l -> l.kind() + "|" + l.amountMinor() + "|" + l.outcome())
                .containsExactlyInAnyOrder("CASH|400|CASH_TO_RETURN", "COLLECT|300|SUCCEEDED", "CARD|300|TERMINAL_REQUIRED");
        // 刷卡那笔还没刷，另外凭授权单再开一张终端退款：同一额度，拒绝
        assertCode(() -> byGrant(so, card, 300, "G1"), ErrorCode.PAY_REFUND_EXCEEDS);
        tapOriginalCard();
        refunds.get(MANAGER, so, whole.refundNo());
        assertRefundedOnce(so, 1000, Map.of(code, 300L, card, 300L));
    }

    @Test
    @DisplayName("★★★ 店员凭授权单从终端退，刷原卡前店长又从订单退：后一次退不成，也不多退；刷完订单记已退款")
    void grantFirstThenManager() {
        String so = prepay(1000);
        String pay = swipe(so, 1000, null);
        var byStaff = byGrant(so, pay, 1000, "G1");
        assertThat(byStaff.status()).isEqualTo("PREPARED");

        assertThat(refund(so, null, "K1").legs()).singleElement().satisfies(l -> {
            assertThat(l.outcome()).isEqualTo("FAILED");
            assertThat(l.failCode()).isEqualTo("PAY_REFUND_EXCEEDS");
        });
        assertThat(prepared).hasSize(1);

        tapOriginalCard();
        assertThat(terminalRefunds.get(STAFF, so, byStaff.refundAttemptNo(), true).status()).isEqualTo("SUCCEEDED");
        assertRefundedOnce(so, 1000, Map.of(pay, 1000L));
    }

    @Test
    @DisplayName("★★ 刷卡退一部分：两条路各退一段，合起来不超过实收")
    void partialRefundsShareOneLimit() {
        String so = prepay(1000);
        String pay = swipe(so, 1000, null);
        var byStaff = byGrant(so, pay, 400, "G1");
        tapOriginalCard();
        terminalRefunds.get(STAFF, so, byStaff.refundAttemptNo(), true);
        assertThat(refunds.preview(MANAGER, so, null).refundableMinor()).isEqualTo(600);
        assertCode(() -> refund(so, 700L, "K1"), ErrorCode.PAY_REFUND_EXCEEDS);

        var rest = refund(so, null, "K2");
        assertThat(rest.amountMinor()).isEqualTo(600);
        tapOriginalCard();
        refunds.get(MANAGER, so, rest.refundNo());
        assertRefundedOnce(so, 1000, Map.of(pay, 1000L));
    }

    // ------------------------------------------------------------------ 核对

    /** 详情逐笔的退法，和统一退款预览真正会分到的一致 */
    private void assertRoutes(String so, String... expected) {
        assertThat(orders.full(E, S, so).payments()).extracting(p -> p.refundRoute() + "|" + p.amountMinor())
                .containsExactlyInAnyOrder(expected);
        assertThat(refunds.preview(MANAGER, so, null).legs()).extracting(l -> l.route() + "|" + l.amountMinor())
                .containsExactlyInAnyOrder(expected);
    }

    private void assertRefundedOnce(String so, long amount, Map<String, Long> atNearPay) {
        assertThat(returned).as("支付服务实际退的").isEqualTo(atNearPay);
        assertThat(jdbc.queryForObject("SELECT CONCAT(status,'|',refunded_minor) FROM ord_store_order"
                + " WHERE store_order_no=?", String.class, so)).isEqualTo("REFUNDED|" + amount);
        assertThat(jdbc.queryForObject("SELECT SUM(-amount_minor) FROM ord_payment WHERE store_order_no=?"
                + " AND purpose='REFUND'", Long.class, so)).as("退款流水").isEqualTo(amount);
        assertThatThrownBy(() -> refund(so, null, "AGAIN" + UUID.randomUUID())).isInstanceOf(BizException.class);
    }

    private static void assertCode(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    // ------------------------------------------------------------------ 收与退

    private RefundResult refund(String so, Long amount, String key) {
        return refunds.refund(MANAGER, new RefundCmd(so, amount, "客人不要了", key + so));
    }

    private StoreTerminalRefundService.RefundView byGrant(String so, String payOrderNo, long amount, String grant) {
        return terminalRefunds.create(STAFF, so, new StoreTerminalRefundService.CreateCmd(grant + so, payOrderNo, amount,
                "AUTO", "客人不要了", grant));
    }

    /** 收款机上刷原卡，把预建好的都退掉 */
    private void tapOriginalCard() {
        prepared.forEach((no, c) -> {
            if (executed.putIfAbsent(no, true) != null) return;
            long total = returned.merge(c.payOrderNo(), c.amountMinor(), Long::sum);
            cards.replaceAll((k, p) -> !p.payOrderNo().equals(c.payOrderNo()) ? p
                    : new StoreTerminalPaymentPort.Payment(p.payOrderNo(), p.outOrderNo(), p.bizNo(), p.storeNo(),
                            p.status(), p.amountMinor(), p.paidMinor(), p.currency(), p.payChannel(), p.channelTradeNo(),
                            total == p.paidMinor() ? "REFUNDED" : "PARTIALLY_REFUNDED", null, null, null, total, null));
        });
    }

    private String swipe(String so, long minor, String share) {
        var a = terminal.create(new StoreTerminalPaymentService.Scope(E, S, "OP1"), so,
                new StoreTerminalPaymentService.CreateCmd("T" + UUID.randomUUID(), "P3-01", minor, "TWD", null, share));
        cards.put(a.attemptNo(), card(a.attemptNo(), so, "SUCCEEDED", minor, minor));
        terminal.apply(a.attemptNo(), null);
        return "PYO-" + a.attemptNo();
    }

    private String scan(String so, long minor, String share) {
        String no = "SOC" + UUID.randomUUID().toString().replace("-", "").substring(0, 28), pay = "PO-" + no;
        attempts.begin(E, S, so, "QR", no, minor, "TWD", Instant.now().plusSeconds(600), "OP1", share);
        attempts.created(no, pay, Instant.now().plusSeconds(300));
        assertThat(settlements.attachCollection(new PaidCollection(pay, S, so, "TWD", minor, "LINEPAY", "LINE_PAY",
                "SCAN_CUSTOMER"))).isTrue();
        return pay;
    }

    private void cash(String so, long minor, String share) {
        cash.record(new OfflineRecordService.Scope(E, S, "OP1"), new OfflineRecordService.RecordCmd(
                UUID.randomUUID().toString(), minor, "TWD", "CASH", so, null, null, null, share));
    }

    private Optional<StoreTerminalPaymentPort.Payment> found(String attemptNo) {
        return Optional.ofNullable(cards.get(attemptNo));
    }

    private static StoreTerminalPaymentPort.Payment card(String no, String so, String status, long due, long paid) {
        return new StoreTerminalPaymentPort.Payment("PYO-" + no, no, so, S, status, due, paid, "TWD", "CARD",
                paid > 0 ? "TX-" + no : null);
    }

    /** 行业端口建的餐饮先付单，待付 */
    private String prepay(long amount) {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String g = "PG" + id, so = "OS" + id;
        jdbc.update("INSERT INTO ord_pay_group (pay_group_no, tenant_no, entity_no, store_no, user_no, status, currency,"
                + " pay_amount, goods_amount, admission_kind, customer_kind, caller, identity_revision, pay_deadline_at,"
                + " client_order_no, created_at, updated_at) VALUES (?, 'MAIN', ?, ?, 'U-FRR', 'WAIT_PAY', 'TWD',"
                + " ?, ?, 'LEGACY_FUNDED', 'USER', 'FOOD', 1, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                g, E, S, amount, amount, System.currentTimeMillis() + 600_000L, "C" + id);
        jdbc.update("INSERT INTO ord_store_order (store_order_no, pay_group_no, tenant_no, entity_no, store_no, user_no,"
                + " status, fulfillment, pay_amount, goods_amount, freight_amount, admission_kind, customer_kind, caller,"
                + " order_kind, identity_revision, inventory_lifecycle_version, order_channel, currency, created_at,"
                + " updated_at) VALUES (?, ?, 'MAIN', ?, ?, 'U-FRR', 'WAIT_PAY', 'DINE_IN', ?, ?, 0,"
                + " 'LEGACY_FUNDED', 'USER', 'FOOD', 'NORMAL', 1, 2, 'ONLINE', 'TWD', CURRENT_TIMESTAMP,"
                + " CURRENT_TIMESTAMP)", so, g, E, S, amount, amount);
        jdbc.update("INSERT INTO ord_item (tenant_no, pay_group_no, store_order_no, line_no, goods_no, sku_no, title,"
                + " price, qty, amount, paid_share_minor, created_at, updated_at) VALUES ('MAIN', ?, ?, ?, 'G1', 'SKU1',"
                + " '牛肉麵', ?, 1, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", g, so, "L" + so, amount, amount, amount);
        return so;
    }
}
