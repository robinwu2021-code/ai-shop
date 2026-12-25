package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.numbering.SequenceNumbers;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.spi.pay.CollectionStatusPort;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.settle.StoreTerminalPaymentPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.UserQueryPort;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.OfflineRecordService.RecordCmd;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreOrderSplitService;
import ai.neargo.shop.trade.service.StoreOrderSplitService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderSplitService.LineRef;
import ai.neargo.shop.trade.service.StoreOrderSplitService.PlanView;
import ai.neargo.shop.trade.service.StoreOrderSplitService.Scope;
import ai.neargo.shop.trade.service.StoreOrderSplitService.ShareView;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import ai.neargo.shop.trade.service.impl.OfflineRecordServiceImpl;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/** TDD-餐饮分账收款：扫码、现金、刷卡都能记到某一份；同一份不收两次、整单不多收；按菜分。支付服务与终端用替身，不真扣款。 */
@SpringBootTest
@ActiveProfiles("test")
class StoreOrderSplitCollectionTest {

    private static final Scope SCOPE = new Scope("SPE", "SPS", "U-CASHIER");
    private static final OfflineRecordService.Scope CASHIER = new OfflineRecordService.Scope("SPE", "SPS", "U-CASHIER");
    private static final StoreTerminalPaymentService.Scope TILL =
            new StoreTerminalPaymentService.Scope("SPE", "SPS", "U-CASHIER");

    @Autowired private StoreOrderSplitService splits;
    @Autowired private StoreOrderSettlementService settlements;
    @Autowired private CollectionAttempts attempts;
    @Autowired private ObjectProvider<CollectionAttempts> attemptBeans;
    @Autowired private StoreTerminalPaymentService terminal;
    @Autowired private StoreOrderRefundService refunds;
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
    @MockitoBean private CollectionStatusPort nearPay;

    private final Map<String, StoreTerminalPaymentPort.Payment> cards = new ConcurrentHashMap<>();
    private OfflineRecordService cash;

    @BeforeEach
    void fakes() {
        cards.clear();
        when(cardMachine.create(any())).thenAnswer(a -> {
            StoreTerminalPaymentPort.Create c = a.getArgument(0);
            return new StoreTerminalPaymentPort.Created(cards.computeIfAbsent(c.attemptNo(), k -> card(k, c.subOrderNo(),
                    "PENDING", c.amountMinor(), 0)), null);
        });
        when(cardMachine.query(any(), any(), any(), any()))
                .thenAnswer(a -> Optional.ofNullable(cards.get(a.<String>getArgument(3))));
        when(cardMachine.query(any(), any(), any(), any(), anyBoolean()))
                .thenAnswer(a -> Optional.ofNullable(cards.get(a.<String>getArgument(3))));
        when(nearPay.voidOne(any(), any(), any())).thenReturn(true);

        var merchants = mock(MerchantQueryPort.class);
        when(merchants.marketOf("SPE")).thenReturn("TW");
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
    @DisplayName("三人分账：扫码、现金、刷卡各一份，合计等于应收；交班、流水、退款每笔只算一次")
    void threeSharesPaidByCodeCashAndCard() {
        String so = sale(100000);
        long shiftStart = System.currentTimeMillis() - 60_000;
        var cashBefore = cash.ownCash(CASHIER, shiftStart);
        var plan = byPerson(so, 3);
        assertThat(plan.shares()).extracting(ShareView::dueMinor).containsExactly(33400L, 33300L, 33300L);
        String qr = share(plan, 0), byCash = share(plan, 1), byCard = share(plan, 2);

        String code = code(so, 33400, qr);
        assertThat(splits.current(SCOPE, so).shares()).extracting(ShareView::collectingAttemptNo)
                .containsExactly(code, null, null);
        paid(so, code, 33400);
        assertThat(attemptStatus(code)).as("到帐即收尾，下一份马上能收").isEqualTo("SUCCEEDED");
        cash(so, 33300, byCash);
        assertThat(orderStatus(so)).isEqualTo("WAIT_PAY");
        var card = card(so, "K" + so, null, byCard);
        assertThat(card.amountMinor()).isEqualTo(33300);
        swipe(so, card.attemptNo());

        assertThat(orderStatus(so)).isEqualTo("COMPLETED");
        var done = splits.current(SCOPE, so);
        assertThat(done.shares()).extracting(ShareView::status).containsOnly("PAID");
        assertThat(done.shares().stream().mapToLong(ShareView::paidMinor).sum()).isEqualTo(100000);
        assertThat(jdbc.queryForList("SELECT split_share_no FROM ord_payment WHERE store_order_no = ? ORDER BY id",
                String.class, so)).containsExactly(qr, byCash, byCard);
        assertThat(collected(so)).isEqualTo(100000);

        // 交班只数现金那一份；退款来源三笔、合计等于实收，整单退正好分到三笔上
        var cashAfter = cash.ownCash(CASHIER, shiftStart);
        assertThat(cashAfter.amountMinor() - cashBefore.amountMinor()).isEqualTo(33300);
        assertThat(cashAfter.count() - cashBefore.count()).isEqualTo(1);
        assertThat(payments.refundSources(so)).hasSize(3)
                .extracting(r -> ((Number) r.get("amount_minor")).longValue())
                .containsExactlyInAnyOrder(33400L, 33300L, 33300L);
        var preview = refunds.preview(new StoreOrderRefundService.Scope("SPE", "SPS", "U-CASHIER", true, true), so, null);
        assertThat(preview.toString()).contains("100000");
    }

    @Test
    @DisplayName("同一份不能收两次：三种方式再收都拒；金额不等于这一份也拒")
    void aPaidShareCannotBeCollectedAgain() {
        String so = sale(100000);
        var plan = byPerson(so, 2);
        String first = share(plan, 0);
        assertCode(() -> cash(so, 40000, first), ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
        assertThat(collected(so)).as("拒绝的一笔不留痕").isZero();
        cash(so, 50000, first);

        assertCode(() -> cash(so, 50000, first), ErrorCode.STORE_ORDER_STATE_INVALID);
        assertCode(() -> code(so, 50000, first), ErrorCode.STORE_ORDER_STATE_INVALID);
        assertCode(() -> card(so, "AGAIN" + so, null, first), ErrorCode.STORE_ORDER_STATE_INVALID);
        assertCode(() -> cash(so, 50000, "SPSNOTMINE"), ErrorCode.STORE_ORDER_STATE_INVALID);
        assertThat(collected(so)).isEqualTo(50000);
    }

    @Test
    @DisplayName("两台收银机同时收同一份：只成一次（现金对现金、扫码对现金、刷卡对扫码）")
    void concurrentTillsCollectAShareOnce() throws Exception {
        for (int round = 0; round < 5; round++) {
            String a = sale(100000);
            String first = share(byPerson(a, 2), 0);
            assertThat(succeeded(race(() -> cash(a, 50000, first), () -> cash(a, 50000, first)))).isEqualTo(1);
            assertThat(collected(a)).isEqualTo(50000);

            String b = sale(100000);
            String shareB = share(byPerson(b, 2), 0);
            // 现金可以撤掉同一份待付的码再收（现有规则），所以看结果：这一份至多被收或占用一次
            race(() -> code(b, 50000, shareB), () -> cash(b, 50000, shareB));
            assertThat(collected(b) + collecting(b)).isEqualTo(50000);

            String c = sale(100000);
            String shareC = share(byPerson(c, 2), 0);
            race(() -> code(c, 50000, shareC), () -> card(c, "R" + c, null, shareC));
            assertThat(collected(c) + collecting(c)).isEqualTo(50000);
        }
    }

    @Test
    @DisplayName("同一请求重送回原结果；同键换一份回冲突")
    void replaysReturnTheOriginalResult() {
        String so = sale(100000);
        var plan = byPerson(so, 3);
        String s1 = share(plan, 0), s2 = share(plan, 1), s3 = share(plan, 2);

        var cmd = new RecordCmd("KEY-" + so, 33400, "TWD", "CASH", so, null, null, null, s1);
        String recordNo = cash.record(CASHIER, cmd).recordNo();
        assertThat(cash.record(CASHIER, cmd).recordNo()).isEqualTo(recordNo);
        assertCode(() -> cash.record(CASHIER, new RecordCmd("KEY-" + so, 33400, "TWD", "CASH", so, null, null, null, s2)),
                ErrorCode.CONFLICT);

        String no = begin(so, 33300, s2, "SOCR" + so);
        assertThat(begin(so, 33300, s2, no)).isEqualTo(no);
        assertCode(() -> begin(so, 33300, s3, no), ErrorCode.CONFLICT);
        assertThat(attempts.collected(no, so, s2)).isEmpty();
        paid(so, no, 33300);
        assertThat(attempts.collected(no, so, s2)).get().extracting(CollectionAttempts.Collected::amountMinor)
                .isEqualTo(33300L);
        assertCode(() -> attempts.collected(no, so, s3), ErrorCode.CONFLICT);

        var card = card(so, "TK" + so, null, s3);
        assertThat(card(so, "TK" + so, null, s3).attemptNo()).isEqualTo(card.attemptNo());
        assertCode(() -> card(so, "TK" + so, null, s2), ErrorCode.CONFLICT);
        swipe(so, card.attemptNo());
        assertThat(card(so, "TK" + so, null, s3).status()).isEqualTo("SUCCEEDED");
        assertThat(collected(so)).isEqualTo(100000);
    }

    @Test
    @DisplayName("收过或正在收一份后不能取消、不能改分账；撤回之后可以")
    void aPlanInUseCannotBeCancelled() {
        String so = sale(100000);
        assertCode(() -> {
            code(so, 100000, null);
            byPerson(so, 2);
        }, ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS);
        assertThat(attempts.revokeActive("SPS", so, "U-CASHIER")).isTrue();

        var plan = byPerson(so, 2);
        code(so, 50000, share(plan, 0));
        assertCode(() -> splits.cancel(SCOPE, plan.planNo(), "不分了"), ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS);
        assertThat(attempts.revokeActive("SPS", so, "U-CASHIER")).isTrue();
        cash(so, 50000, share(plan, 0));
        assertCode(() -> splits.cancel(SCOPE, plan.planNo(), "不分了"), ErrorCode.STORE_ORDER_STATE_INVALID);
        assertCode(() -> byPerson(so, 3), ErrorCode.CONFLICT);

        String other = sale(100000);
        var free = byPerson(other, 2);
        code(other, 50000, share(free, 0));
        attempts.revokeActive("SPS", other, "U-CASHIER");
        assertThat(splits.cancel(SCOPE, free.planNo(), "不分了").status()).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("一份还在收时收另一份：拒绝，且不作废别人的码；同一份换码照旧新替旧")
    void anotherShareDoesNotRetireThisSharesCode() {
        String so = sale(100000);
        var plan = byPerson(so, 2);
        String code = code(so, 50000, share(plan, 0));
        assertCode(() -> code(so, 50000, share(plan, 1)), ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS);
        assertCode(() -> card(so, "O" + so, null, share(plan, 1)), ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS);
        assertCode(() -> cash(so, 50000, share(plan, 1)), ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS);
        assertThat(attemptStatus(code)).isEqualTo("PENDING");

        String newer = code(so, 50000, share(plan, 0));
        assertThat(attemptStatus(code)).isEqualTo("REPLACED");
        assertThat(attemptStatus(newer)).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("换码后旧码才到帐：不算到新码头上，新码仍占着订单")
    void aLatePaymentOfTheReplacedCodeIsNotTakenForTheNewOne() {
        String so = sale(100000);
        var plan = byPerson(so, 2);
        String old = code(so, 50000, share(plan, 0));
        String creating = begin(so, 50000, share(plan, 0), "SOCN" + so);   // 新码建单中，还没有支付单号
        assertThat(settlements.attachCollection(collection(so, "PO-" + old, 50000))).isTrue();
        assertThat(attemptStatus(creating)).isEqualTo("CREATING");
        assertThat(splits.current(SCOPE, so).shares()).extracting(ShareView::paidMinor).containsExactly(50000L, 0L);
    }

    @Test
    @DisplayName("现金不能让合计超过应收，有没有分账都一样")
    void cashCannotExceedTheOrderOnceSplit() {
        String so = sale(100000);
        var plan = byPerson(so, 2);
        assertCode(() -> cash(so, 100100, null), ErrorCode.STORE_ORDER_PAYMENT_OVER_DUE);
        // 旧客户端不带份额：按序号往下填，之后按份只能收剩下的
        cash(so, 70000, null);
        assertThat(splits.current(SCOPE, so).shares()).extracting(ShareView::paidMinor).containsExactly(50000L, 20000L);
        assertThat(splits.shareDue("SPE", "SPS", so, share(plan, 1))).isEqualTo(30000);
        cash(so, 30000, share(plan, 1));
        assertThat(orderStatus(so)).isEqualTo("COMPLETED");

        String plain = sale(100000);
        assertCode(() -> cash(plain, 100100, null), ErrorCode.STORE_ORDER_PAYMENT_OVER_DUE);
        assertThat(collected(plain)).as("拒绝的一笔不留痕").isZero();
        assertCode(() -> cash(sale(100000), 50000, "SPS1"), ErrorCode.STORE_ORDER_STATE_INVALID);
    }

    @Test
    @DisplayName("没有分账：出码、刷卡仍须等于整单剩余")
    void withoutASplitTheWholeRemainderIsStillRequired() {
        String so = sale(100000);
        assertCode(() -> code(so, 50000, null), ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
        assertCode(() -> card(so, "P" + so, 50000L, null), ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
        paid(so, code(so, 100000, null), 100000);
        assertThat(orderStatus(so)).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("作废、更正一份的现金：那一份跟着变；更正不能超过应收")
    void voidingACashShareReopensIt() {
        String so = sale(100000);
        var plan = byPerson(so, 2);
        var row = cash(so, 50000, share(plan, 0));
        var fixed = cash.correct(CASHIER, row.recordNo(),
                new OfflineRecordService.CorrectCmd(20000, "TWD", "CASH", null, "点错", row.version()));
        assertThat(splits.current(SCOPE, so).shares().getFirst()).extracting(ShareView::paidMinor, ShareView::status)
                .containsExactly(20000L, "PARTIAL");
        assertCode(() -> cash.correct(CASHIER, row.recordNo(),
                new OfflineRecordService.CorrectCmd(100100, "TWD", "CASH", null, "点错", fixed.version())),
                ErrorCode.STORE_ORDER_PAYMENT_OVER_DUE);

        cash.voidRecord(CASHIER, row.recordNo(), new OfflineRecordService.VoidCmd("收错", fixed.version()));
        assertThat(splits.current(SCOPE, so).shares()).extracting(ShareView::status).containsOnly("UNPAID");
        cash(so, 50000, share(plan, 0));
        cash(so, 50000, share(plan, 1));
        assertThat(orderStatus(so)).isEqualTo("COMPLETED");
        assertThat(collected(so)).isEqualTo(100000);
    }

    @Test
    @DisplayName("分账之前收的定金不能在分账期间作废")
    void moneyTakenBeforeTheSplitIsFixed() {
        String so = sale(100000);
        var before = cash(so, 40000, null);
        var plan = byPerson(so, 2);
        assertThat(plan.effectiveAmountMinor()).isEqualTo(60000);
        assertCode(() -> cash.voidRecord(CASHIER, before.recordNo(),
                new OfflineRecordService.VoidCmd("x", before.version())), ErrorCode.STORE_ORDER_STATE_INVALID);
        cash(so, 30000, share(plan, 0));
        cash(so, 30000, share(plan, 1));
        assertThat(orderStatus(so)).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("按菜分：服务费按菜的金额摊，合计等于应收；逐份收完付清")
    void byLineCoversDishesServiceChargeAndDiscount() {
        // 菜 300、菜 100×2、服务费 50，整单减 55：应付 495
        String so = sale(49500);
        line(so, 1, 30000);
        line(so, 2, 20000);
        line(so, 1, 5000);
        var shares = List.of(List.of(new LineRef(1, 1)), List.of(new LineRef(2, 2)));
        var cmd = new CreateCmd(so, "BY_LINE", null, null, shares, List.of(3), "各付各的");
        assertCode(() -> splits.create(SCOPE, new CreateCmd(so, "BY_LINE", null, null, shares, null, "漏了服务费")),
                ErrorCode.BAD_REQUEST);

        var plan = splits.create(SCOPE, cmd);
        assertThat(plan.shares()).extracting(ShareView::dueMinor).containsExactly(29700L, 19800L);
        assertThat(plan.shares()).extracting(ShareView::lines).containsExactlyElementsOf(shares);
        cash(so, 29700, share(plan, 0));
        assertThat(splits.create(SCOPE, cmd).planNo()).as("收过一份后重送仍认得").isEqualTo(plan.planNo());
        paid(so, code(so, 19800, share(plan, 1)), 19800);
        assertThat(orderStatus(so)).isEqualTo("COMPLETED");
    }

    // ------------------------------------------------------------------ helpers

    private PlanView byPerson(String so, int persons) {
        return splits.create(SCOPE, new CreateCmd(so, "BY_PERSON", persons, null, "分开付"));
    }

    private static String share(PlanView plan, int index) {
        return plan.shares().get(index).shareNo();
    }

    private OfflineRecordService.OfflineRecordView cash(String so, long minor, String shareNo) {
        return cash.record(CASHIER, new RecordCmd(UUID.randomUUID().toString(), minor, "TWD", "CASH", so, null, null,
                null, shareNo));
    }

    /** 出一张待付的码：占位 + near-pay 建单成功 */
    private String code(String so, long minor, String shareNo) {
        String no = begin(so, minor, shareNo, "SOC" + UUID.randomUUID().toString().replace("-", "").substring(0, 28));
        attempts.created(no, "PO-" + no, Instant.now().plusSeconds(300));
        return no;
    }

    private String begin(String so, long minor, String shareNo, String no) {
        return attempts.begin("SPE", "SPS", so, "QR", no, minor, "TWD", Instant.now().plusSeconds(600), "U-CASHIER",
                shareNo).attemptNo();
    }

    private void paid(String so, String attemptNo, long minor) {
        assertThat(settlements.attachCollection(collection(so, "PO-" + attemptNo, minor))).isTrue();
    }

    private static PaidCollection collection(String so, String payOrderNo, long minor) {
        return new PaidCollection(payOrderNo, "SPS", so, "TWD", minor, "LINEPAY");
    }

    private StoreTerminalPaymentService.AttemptView card(String so, String key, Long minor, String shareNo) {
        return terminal.create(TILL, so,
                new StoreTerminalPaymentService.CreateCmd(key, "P3-01", minor, "TWD", null, shareNo));
    }

    private void swipe(String so, String attemptNo) {
        var p = cards.get(attemptNo);
        cards.put(attemptNo, card(attemptNo, so, "SUCCEEDED", p.amountMinor(), p.amountMinor()));
        terminal.apply(attemptNo, null);
        assertThat(attemptStatus(attemptNo)).isEqualTo("SUCCEEDED");
    }

    private static StoreTerminalPaymentPort.Payment card(String no, String so, String status, long due, long paid) {
        return new StoreTerminalPaymentPort.Payment("PYO-" + no, no, so, "SPS", status, due, paid, "TWD", "CARD",
                paid > 0 ? "TX-" + no : null);
    }

    private String attemptStatus(String no) {
        return jdbc.queryForObject("SELECT status FROM ord_terminal_payment WHERE attempt_no = ?", String.class, no);
    }

    private String orderStatus(String so) {
        return jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no = ?", String.class, so);
    }

    private long collected(String so) {
        return settlements.paidMinor("SPE", "SPS", so, "TWD");
    }

    private long collecting(String so) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM ord_terminal_payment WHERE store_order_no = ?"
                + " AND status IN ('CREATING','PENDING','UNKNOWN','CLOSING')", Long.class, so);
    }

    private static long succeeded(List<Object> results) {
        return results.stream().filter(r -> !(r instanceof RuntimeException)).count();
    }

    /** 两台收银机同时起跑；输的只能是业务拒绝 */
    private static List<Object> race(Supplier<?> a, Supplier<?> b) throws Exception {
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var futures = new ArrayList<Future<Object>>();
            for (Supplier<?> action : List.of(a, b)) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return (Object) action.get();
                    } catch (BizException refused) {
                        return refused;
                    }
                }));
            }
            start.countDown();
            var out = new ArrayList<Object>();
            for (var f : futures) out.add(f.get());
            return out;
        } finally {
            pool.shutdown();
        }
    }

    private static void assertCode(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private void line(String so, int qty, long amount) {
        jdbc.update("INSERT INTO ord_item (store_order_no, pay_group_no, goods_no, sku_no, title, price, qty, amount,"
                + " tenant_no, created_at, updated_at) VALUES (?, ?, 'G', 'K', '菜', ?, ?, ?, 'MAIN', CURRENT_TIMESTAMP,"
                + " CURRENT_TIMESTAMP)", so, "PG" + so.substring(2), amount / qty, qty, amount);
    }

    /** 门店散客零售单：合并支付单 + 一张门店订单 */
    private String sale(long amount) {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String g = "PG" + id;
        String so = "SO" + id;
        jdbc.update("INSERT INTO ord_pay_group (pay_group_no, tenant_no, entity_no, store_no, status, currency, pay_amount,"
                + " goods_amount, admission_kind, customer_kind, caller, operation_no, client_order_no, identity_revision,"
                + " created_at, updated_at) VALUES (?, 'MAIN', 'SPE', 'SPS', 'WAIT_PAY', 'TWD', ?, ?, 'STORE_SALE', 'WALK_IN',"
                + " 'RETAIL', ?, ?, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", g, amount, amount, "OP" + id, "C" + id);
        jdbc.update("INSERT INTO ord_store_order (store_order_no, pay_group_no, tenant_no, entity_no, store_no, status,"
                + " pay_amount, goods_amount, freight_amount, admission_kind, customer_kind, caller, identity_revision,"
                + " order_channel, created_at, updated_at) VALUES (?, ?, 'MAIN', 'SPE', 'SPS', 'WAIT_PAY', ?, ?, 0,"
                + " 'STORE_SALE', 'WALK_IN', 'RETAIL', NULL, 'STORE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                so, g, amount, amount);
        return so;
    }
}
