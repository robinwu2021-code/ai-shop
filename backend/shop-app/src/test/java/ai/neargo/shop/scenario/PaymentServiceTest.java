package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.OrderPlacementPort;
import ai.neargo.shop.spi.trade.OrderPlacementPort.Identity;
import ai.neargo.shop.spi.trade.OrderPlacementPort.Line;
import ai.neargo.shop.spi.trade.OrderPlacementPort.Place;
import ai.neargo.shop.spi.trade.OrderPlacementPort.Placement;
import ai.neargo.shop.spi.trade.OrderPlacementPort.SourceKey;
import ai.neargo.shop.spi.trade.PaymentPort;
import ai.neargo.shop.spi.trade.PaymentPort.Open;
import ai.neargo.shop.spi.trade.PaymentPort.Payable;
import ai.neargo.shop.spi.trade.PaymentPort.Record;
import ai.neargo.shop.spi.trade.PaymentPort.Reverse;
import ai.neargo.shop.spi.trade.PaymentPort.Scope;
import ai.neargo.shop.spi.trade.PaymentPort.Settle;
import ai.neargo.shop.spi.trade.VisitPort;
import ai.neargo.shop.trade.policy.QuoteConfirmationDigest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/** T2 收款 + T7 状态机（TDD-主干挂接端口 §2.7）：跑在按设计结构单独建的交易库上。 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "shop.test.trade-db=separate")
@DisplayName("交易 · 收款 PaymentPort")
class PaymentServiceTest {
    @Autowired PaymentPort port;
    @Autowired OrderPlacementPort placements;
    @Autowired VisitPort visits;
    @Autowired JdbcTemplate main;
    @Value("${shop.test.trade-db.schema}") String trade;

    final String store = "S" + uid(8);
    final Identity id = new Identity("MAIN", "E" + uid(8), store, null, "U1");
    final Scope scope = new Scope("MAIN", id.entityNo(), store);

    @BeforeAll
    static void mysqlOnly() {
        assumeTrue("mysql".equalsIgnoreCase(System.getenv("SHOP_TEST_DB")), "交易库单独建只在 SHOP_TEST_DB=mysql 时可用");
    }

    @Test
    void postpaidCheckoutOpensAnOfflinePaymentSealsItAndSettlesOnceFullyCollected() {
        String checkNo = visit();
        SourceKey svcKey = new SourceKey("VISIT_BATCH", "B" + uid(8), 1);
        Placement svc = postpaid(svcKey, checkNo, "SVC1", "SERVICE", 8000);
        Placement goods = postpaid(new SourceKey("VISIT_BATCH", "B" + uid(8), 1), checkNo, "SKU1", "GOODS", 2000);
        List<String> subs = List.of(svc.subOrderNo(), goods.subOrderNo());

        Payable p = port.open(new Open(scope, "U1", "OP" + uid(8), true, checkNo, subs, "POS"));
        String op = opOf(p);
        assertThat(p.orderNo()).startsWith("PO");
        assertThat(p.status()).isEqualTo("WAIT_OFFLINE_PAY");
        assertThat(p.payAmountMinor()).isEqualTo(10000);
        assertThat(p.paidMinor()).isZero();
        assertThat(count("ord_store_order WHERE pay_group_no=?", p.orderNo())).isEqualTo(2);
        assertThat(count("ord_item WHERE pay_group_no=?", p.orderNo())).isEqualTo(2);
        assertThat(port.open(new Open(scope, "U1", op, true, checkNo, subs, "POS")).orderNo()).isEqualTo(p.orderNo());
        assertConflict(() -> port.open(new Open(scope, "U1", op, true, checkNo, List.of(svc.subOrderNo()), "POS")));
        assertConflict(() -> placements.place(place(svcKey, "POSTPAY", checkNo,
                quote(new QL("Q9", "SVC9", "SERVICE", "1", 100, 100)), List.of(line("more", "SVC9", "SERVICE", "Q9")))));
        assertConflict(() -> port.settle(new Settle(scope, "U1", p.orderNo(), p.version())));

        Payable cash = port.record(rec(p.orderNo(), "rk1", "CASH", 6000));
        assertThat(cash.paidMinor()).isEqualTo(6000);
        assertThat(port.record(rec(p.orderNo(), "rk1", "CASH", 6000)).receipts()).hasSize(1);
        assertConflict(() -> port.record(rec(p.orderNo(), "rk1", "CASH", 5000)));
        assertConflict(() -> port.record(rec(p.orderNo(), "rk2", "CARD", 4001)));
        Payable full = port.record(rec(p.orderNo(), "rk2", "CARD", 4000));
        assertThat(full.paidMinor()).isEqualTo(10000);

        assertConflict(() -> port.settle(new Settle(scope, "U1", p.orderNo(), full.version() + 1)));
        Payable paid = port.settle(new Settle(scope, "U1", p.orderNo(), full.version()));
        assertThat(paid.status()).isEqualTo("PAID");
        assertThat(paid.subOrders()).filteredOn(s -> s.subOrderNo().equals(svc.subOrderNo())).singleElement()
                .satisfies(s -> assertThat(s.status()).isEqualTo("FULFILLING"));
        assertThat(paid.subOrders()).filteredOn(s -> s.subOrderNo().equals(goods.subOrderNo())).singleElement()
                .satisfies(s -> assertThat(s.status()).isEqualTo("WAIT_FULFILL"));
        assertThat(count("ord_pay_group WHERE pay_group_no=? AND pay_channel='MIXED' AND offline_confirmed_by='U1'"
                + " AND paid_at IS NOT NULL", p.orderNo())).isEqualTo(1);
        assertThat(port.settle(new Settle(scope, "U1", p.orderNo(), full.version())).status()).isEqualTo("PAID");
        assertConflict(() -> port.record(rec(p.orderNo(), "rk3", "CASH", 1)));
        assertConflict(() -> placements.voidPlacement(id, svcKey, "CANCEL"));
    }

    @Test
    void aMistakenReceiptCanBeReversedBeforeSettlement() {
        Placement s = postpaid(new SourceKey("VISIT_BATCH", "B" + uid(8), 1), null, "SKU1", "GOODS", 3000);
        Payable p = port.open(new Open(scope, "U1", "OP" + uid(8), true, null, List.of(s.subOrderNo()), "POS"));
        Payable wrong = port.record(rec(p.orderNo(), "rk1", "CASH", 3000));
        String recordNo = wrong.receipts().get(0).recordNo();
        Payable back = port.reverse(new Reverse(scope, "U1", p.orderNo(), recordNo, "typo"));
        assertThat(back.paidMinor()).isZero();
        assertThat(back.receipts()).singleElement().satisfies(r -> assertThat(r.status()).isEqualTo("REVERSED"));
        assertThat(port.reverse(new Reverse(scope, "U1", p.orderNo(), recordNo, "typo")).paidMinor()).isZero();
        assertConflict(() -> port.settle(new Settle(scope, "U1", p.orderNo(), back.version())));
        Payable ok = port.record(rec(p.orderNo(), "rk2", "CARD", 3000));
        assertThat(port.settle(new Settle(scope, "U1", p.orderNo(), ok.version())).status()).isEqualTo("PAID");
        assertConflict(() -> port.reverse(new Reverse(scope, "U1", p.orderNo(), ok.receipts().get(1).recordNo(), "late")));
    }

    @Test
    void prepaidOrderFromPlacementIsSealedAndSettledThroughTheChannelEdge() {
        SourceKey key = new SourceKey("CART", "C" + uid(8), 1);
        Placement pre = placements.place(place(key, "PREPAY", null, quote(new QL("Q1", "SKU1", "GOODS", "1", 500, 500)),
                List.of(line("a", "SKU1", "GOODS", "Q1"))));
        assertConflict(() -> port.open(new Open(scope, "U1", "OP" + uid(8), true, null, List.of(pre.subOrderNo()), "MP")));
        Payable p = port.open(new Open(scope, "U1", "OP" + uid(8), false, null, List.of(pre.subOrderNo()), "MP"));
        assertThat(p.orderNo()).isEqualTo(pre.orderNo());
        assertThat(p.status()).isEqualTo("WAIT_PAY");
        assertConflict(() -> placements.place(place(key, "PREPAY", null, quote(new QL("Q2", "SKU2", "GOODS", "1", 100, 100)),
                List.of(line("b", "SKU2", "GOODS", "Q2")))));
        Payable got = port.record(new Record(scope, "U1", p.orderNo(), "cb1", PaymentPort.ONLINE, "WECHAT", 500,
                "PAY" + uid(10), "T" + uid(10), null, null));
        Payable paid = port.settle(new Settle(scope, "U1", p.orderNo(), got.version()));
        assertThat(paid.status()).isEqualTo("PAID");
        assertThat(paid.subOrders()).singleElement().satisfies(s -> assertThat(s.status()).isEqualTo("WAIT_FULFILL"));
        assertThat(port.find(scope, p.orderNo())).hasValueSatisfying(f -> assertThat(f.paidMinor()).isEqualTo(500));
    }

    @Test
    void subOrdersWithAndWithoutAPaymentOrderCannotBeCheckedOutTogether() {
        Placement pre = placements.place(place(new SourceKey("CART", "C" + uid(8), 1), "PREPAY", null,
                quote(new QL("Q1", "SKU1", "GOODS", "1", 500, 500)), List.of(line("a", "SKU1", "GOODS", "Q1"))));
        Placement post = postpaid(new SourceKey("VISIT_BATCH", "B" + uid(8), 1), null, "SKU1", "GOODS", 100);
        assertConflict(() -> port.open(new Open(scope, "U1", "OP" + uid(8), false, null,
                List.of(pre.subOrderNo(), post.subOrderNo()), "POS")));
        Scope other = new Scope("MAIN", id.entityNo(), "S" + uid(8));
        assertThatThrownBy(() -> port.open(new Open(other, "U1", "OP" + uid(8), true, null, List.of(post.subOrderNo()), "POS")))
                .isInstanceOf(BizException.class);
    }

    // —— helpers ——

    record QL(String no, String sku, String kind, String qty, long unitPrice, long receivable) {}

    String opOf(Payable p) {
        return main.queryForObject("SELECT operation_no FROM `" + trade + "`.ord_pay_group WHERE pay_group_no=?", String.class,
                p.orderNo());
    }

    Record rec(String orderNo, String key, String method, long amount) {
        return new Record(scope, "U1", orderNo, key, PaymentPort.OFFLINE, method, amount, null, null, "SHIFT1", null);
    }

    String visit() {
        return visits.open(new VisitPort.Open(new VisitPort.Scope("MAIN", id.entityNo(), store), "U1", "v" + uid(6),
                "DINE", "T1", 2, "POSTPAY", LocalDate.of(2026, 12, 4), null, null, null, null, null, null, null, null, 0,
                null, null, null)).checkNo();
    }

    Placement postpaid(SourceKey key, String checkNo, String sku, String kind, long amount) {
        return placements.place(place(key, "POSTPAY", checkNo, quote(new QL("Q1", sku, kind, "1", amount, amount)),
                List.of(line("l1", sku, kind, "Q1"))));
    }

    String quote(QL... lines) {
        String quoteNo = "PQ" + uid(20);
        long total = 0;
        for (QL l : lines) total += l.receivable();
        main.update("INSERT INTO `" + trade + "`.ord_price_quote (tenant_no, quote_no, entity_no, store_no, currency,"
                + " economics_hash, status, receivable_minor, goods_minor, expires_at)"
                + " VALUES ('MAIN',?,?,?,'TWD',?,'ACTIVE',?,?,UTC_TIMESTAMP(3) + INTERVAL 1 HOUR)",
                quoteNo, id.entityNo(), store, "d".repeat(64), total, total);
        int sort = 0;
        for (QL l : lines) {
            main.update("INSERT INTO `" + trade + "`.ord_price_quote_line (tenant_no, quote_line_no, quote_no,"
                    + " pricing_unit_ref, source_line_no, invoice_line_ref, goods_no, sku_no, line_kind, quantity_start,"
                    + " quantity_end, quantity, unit_price_minor, goods_minor, price_adjustment_minor,"
                    + " activity_discount_minor, coupon_discount_minor, manual_discount_minor, points_discount_minor,"
                    + " waiver_minor, fee_minor, net_minor, tax_minor, receivable_minor, consideration_offset_minor,"
                    + " invoice_base_minor, tax_class, eligibility_snapshot, source_snapshot, sort_order)"
                    + " VALUES ('MAIN',?,?,?,?,?,?,?,?,0,?,?,?,?,0,0,0,0,0,0,0,?,0,?,0,?,'STD','{}','{}',?)",
                    qref(quoteNo, l.no()), quoteNo, uid(16), l.no(), l.no(), "G-" + l.sku(), l.sku(), l.kind(), l.qty(),
                    l.qty(), l.unitPrice(), l.receivable(), l.receivable(), l.receivable(), l.receivable(), sort++);
        }
        return quoteNo;
    }

    Place place(SourceKey key, String mode, String checkNo, String quoteNo, List<Line> lines) {
        List<Line> bound = lines.stream().map(l -> new Line(l.lineKey(), l.skuNo(), l.quantity(), l.uom(), l.lineKind(),
                qref(quoteNo, l.quoteLineRef()))).toList();
        return new Place(id, key, "RETAIL", mode, checkNo, quoteNo, confirmed(quoteNo), null, bound);
    }

    /** 报价引擎发给调用方的确认摘要（TDD-T0报价接主干开单 §2.4）。 */
    String confirmed(String quoteNo) {
        var row = main.queryForMap("SELECT economics_hash, expires_at FROM `" + trade + "`.ord_price_quote WHERE quote_no=?",
                quoteNo);
        Object at = row.get("expires_at");
        return QuoteConfirmationDigest.of(quoteNo, (String) row.get("economics_hash"),
                at instanceof java.sql.Timestamp t ? t.toLocalDateTime() : (java.time.LocalDateTime) at);
    }

    static String qref(String quoteNo, String local) {
        return local + "-" + quoteNo.substring(2, 16);
    }

    static Line line(String key, String sku, String kind, String quoteLine) {
        return new Line(key, sku, BigDecimal.ONE, "EA", kind, quoteLine);
    }

    int count(String fromWhere, Object... args) {
        return main.queryForObject("SELECT COUNT(*) FROM `" + trade + "`." + fromWhere, Integer.class, args);
    }

    static void assertConflict(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    static String uid(int n) {
        return UUID.randomUUID().toString().replace("-", "").substring(0, n);
    }
}
