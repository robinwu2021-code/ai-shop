package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.OrderPlacementPort;
import ai.neargo.shop.spi.trade.OrderPlacementPort.ExecutionStart;
import ai.neargo.shop.spi.trade.OrderPlacementPort.Identity;
import ai.neargo.shop.spi.trade.OrderPlacementPort.Line;
import ai.neargo.shop.spi.trade.OrderPlacementPort.Place;
import ai.neargo.shop.spi.trade.OrderPlacementPort.Placement;
import ai.neargo.shop.spi.trade.OrderPlacementPort.SourceKey;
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

/** T1 开单（TDD-主干挂接端口 §2.6）：跑在按设计结构单独建的交易库上。 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "shop.test.trade-db=separate")
@DisplayName("交易 · 开单 OrderPlacementPort")
class OrderPlacementServiceTest {
    @Autowired OrderPlacementPort port;
    @Autowired VisitPort visits;
    @Autowired JdbcTemplate main;
    @Value("${shop.test.trade-db.schema}") String trade;

    final String store = "S" + uid(8);
    final Identity id = new Identity("MAIN", "E" + uid(8), store, null, "U1");

    @BeforeAll
    static void mysqlOnly() {
        assumeTrue("mysql".equalsIgnoreCase(System.getenv("SHOP_TEST_DB")), "交易库单独建只在 SHOP_TEST_DB=mysql 时可用");
    }

    @Test
    void prepaidPlacementTakesPricesFromTheQuoteAndReplaysByBusinessKey() {
        String quote = quote(new QL("Q1", "SKU1", "GOODS", "2", 500, 900), new QL("Q2", "SKU2", "GOODS", "1", 300, 300));
        SourceKey key = new SourceKey("CART", "C" + uid(8), 1);
        List<Line> lines = List.of(line("a", "SKU1", "2", "GOODS", "Q1"), line("b", "SKU2", "1", "GOODS", "Q2"));
        Placement p = port.place(place(key, "PREPAY", null, quote, lines));
        assertThat(p.status()).isEqualTo("WAIT_PAY");
        assertThat(p.orderNo()).startsWith("PO");
        assertThat(p.payAmountMinor()).isEqualTo(1200);
        assertThat(p.currency()).isEqualTo("TWD");
        assertThat(p.lines()).extracting(OrderPlacementPort.PlacedLine::amountMinor).containsExactly(900L, 300L);
        assertThat(count("ord_pay_group WHERE pay_group_no=? AND pay_amount=1200", p.orderNo())).isEqualTo(1);
        assertThat(count("ord_price_quote WHERE quote_no=? AND status='CONSUMED' AND retained_ref=?", quote, p.subOrderNo()))
                .isEqualTo(1);

        Placement replay = port.place(place(key, "PREPAY", null, quote, lines));
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.subOrderNo()).isEqualTo(p.subOrderNo());
        assertThat(replay.payAmountMinor()).isEqualTo(1200);
        assertConflict(() -> port.place(place(key, "PREPAY", null, quote,
                List.of(line("a", "SKU1", "3", "GOODS", "Q1")))));
        assertThat(port.findPlacement(id, key)).hasValueSatisfying(f -> assertThat(f.subOrderNo()).isEqualTo(p.subOrderNo()));
    }

    @Test
    void quoteMustBeActiveForThisStoreAndMatchTheConfirmedDigestAndLines() {
        String quote = quote(new QL("Q1", "SKU1", "GOODS", "1", 500, 500));
        SourceKey key = new SourceKey("CART", "C" + uid(8), 1);
        assertConflict(() -> port.place(new Place(id, key, "RETAIL", "PREPAY", null, quote, "f".repeat(64), null,
                List.of(line("a", "SKU1", "1", "GOODS", qref(quote, "Q1"))))));
        assertConflict(() -> port.place(place(key, "PREPAY", null, quote, List.of(line("a", "SKU9", "1", "GOODS", "Q1")))));
        assertConflict(() -> port.place(place(key, "PREPAY", null, quote, List.of(line("a", "SKU1", "2", "GOODS", "Q1")))));
        assertThat(port.findPlacement(id, key)).isEmpty();
    }

    @Test
    void servicePostpaidAttachesToTheVisitAppendsWhileUnpaidAndStartsExecution() {
        VisitPort.Visit visit = visits.open(new VisitPort.Open(scope(), "U1",
                "v" + uid(6), "SERVICE", "R1", 1, "POSTPAY", LocalDate.of(2026, 12, 4), null, null, null, null, null,
                null, null, null, 0, null, null, null));
        SourceKey key = new SourceKey("APPOINTMENT", "A" + uid(8), 1);
        String q1 = quote(new QL("Q1", "SVC1", "SERVICE", "1", 8000, 8000));
        Placement p = port.place(place(key, "POSTPAY", visit.checkNo(), q1, List.of(line("i1", "SVC1", "1", "SERVICE", "Q1"))));
        assertThat(p.orderNo()).isNull();
        assertThat(p.lines()).singleElement().satisfies(l -> assertThat(l.unitNo()).startsWith("FU"));
        String unitNo = p.lines().get(0).unitNo();

        String q2 = quote(new QL("Q2", "SVC2", "SERVICE", "1", 3000, 3000));
        Placement more = port.place(place(key, "POSTPAY", visit.checkNo(), q2, List.of(line("i2", "SVC2", "1", "SERVICE", "Q2"))));
        assertThat(more.payAmountMinor()).isEqualTo(11000);
        assertThat(more.lines()).hasSize(2);
        VisitPort.Visit attached = visits.get(scope(), visit.checkNo()).orElseThrow();
        assertThat(attached.lines()).extracting(VisitPort.Line::batchNo).containsOnly(p.subOrderNo()).hasSize(2);

        ExecutionStart start = new ExecutionStart("MAIN", id.entityNo(), store, unitNo, "TASK1", "PERSON", "EMP1",
                visit.checkNo(), "U1");
        var reserved = port.reserveExecution(start);
        assertThat(reserved.attemptNo()).isEqualTo(1);
        assertThat(reserved.state()).isEqualTo("PREPARED");
        var started = port.recordStarted(start);
        assertThat(started.execution().executionNo()).isEqualTo(reserved.executionNo());
        assertThat(started.execution().state()).isEqualTo("DOING");
        assertThat(port.recordStarted(start).startedAt()).isEqualTo(started.startedAt());
        assertThat(count("ord_fulfillment_unit WHERE unit_no=? AND state='DOING' AND current_execution_no=?", unitNo,
                reserved.executionNo())).isEqualTo(1);
        assertConflict(() -> port.voidPlacement(id, key, "CANCEL"));
    }

    @Test
    void newRevisionVoidsTheUnpaidOldOneAndOlderRevisionsOrPaidOrdersAreRejected() {
        VisitPort.Visit visit = visits.open(new VisitPort.Open(scope(), "U1",
                "v" + uid(6), "DINE", "T1", 2, "POSTPAY", LocalDate.of(2026, 12, 4), null, null, null, null, null,
                null, null, null, 0, null, null, null));
        String no = "A" + uid(8);
        Placement r1 = port.place(place(new SourceKey("APPOINTMENT", no, 1), "POSTPAY", visit.checkNo(),
                quote(new QL("Q1", "SKU1", "GOODS", "1", 100, 100)), List.of(line("x", "SKU1", "1", "GOODS", "Q1"))));
        Placement r2 = port.place(place(new SourceKey("APPOINTMENT", no, 2), "POSTPAY", visit.checkNo(),
                quote(new QL("Q1", "SKU1", "GOODS", "1", 100, 100)), List.of(line("x", "SKU1", "1", "GOODS", "Q1"))));
        assertThat(r2.subOrderNo()).isNotEqualTo(r1.subOrderNo());
        assertThat(port.findPlacement(id, new SourceKey("APPOINTMENT", no, 1)).orElseThrow().status()).isEqualTo("CANCELLED");
        assertThat(visits.get(scope(), visit.checkNo()).orElseThrow().lines())
                .extracting(VisitPort.Line::batchNo).containsExactly(r2.subOrderNo());
        assertConflict(() -> port.place(place(new SourceKey("APPOINTMENT", no, 1), "POSTPAY", visit.checkNo(),
                quote(new QL("Q1", "SKU1", "GOODS", "1", 100, 100)), List.of(line("y", "SKU1", "1", "GOODS", "Q1")))));

        main.update("UPDATE `" + trade + "`.ord_store_order SET status='PAID' WHERE store_order_no=?", r2.subOrderNo());
        assertConflict(() -> port.place(place(new SourceKey("APPOINTMENT", no, 2), "POSTPAY", visit.checkNo(),
                quote(new QL("Q2", "SKU2", "GOODS", "1", 100, 100)), List.of(line("y", "SKU2", "1", "GOODS", "Q2")))));
        assertConflict(() -> port.voidPlacement(id, new SourceKey("APPOINTMENT", no, 2), "CANCEL"));
        assertConflict(() -> port.place(place(new SourceKey("APPOINTMENT", no, 3), "POSTPAY", visit.checkNo(),
                quote(new QL("Q1", "SKU1", "GOODS", "1", 100, 100)), List.of(line("x", "SKU1", "1", "GOODS", "Q1")))));
    }

    @Test
    void voidPlacementCancelsAnUnpaidOrderOnceAndReplays() {
        SourceKey key = new SourceKey("CART", "C" + uid(8), 1);
        Placement p = port.place(place(key, "PREPAY", null, quote(new QL("Q1", "SKU1", "GOODS", "1", 100, 100)),
                List.of(line("a", "SKU1", "1", "GOODS", "Q1"))));
        assertThat(port.voidPlacement(id, key, "BUYER").status()).isEqualTo("CANCELLED");
        assertThat(port.voidPlacement(id, key, "BUYER").replayed()).isTrue();
        assertThat(count("ord_pay_group WHERE pay_group_no=? AND status='CANCELLED'", p.orderNo())).isEqualTo(1);
        assertConflict(() -> port.place(place(key, "PREPAY", null, quote(new QL("Q2", "SKU2", "GOODS", "1", 100, 100)),
                List.of(line("b", "SKU2", "1", "GOODS", "Q2")))));
    }

    // —— helpers ——

    record QL(String no, String sku, String kind, String qty, long unitPrice, long receivable) {}

    String quote(QL... lines) {
        String quoteNo = "PQ" + uid(20);
        String digest = "d".repeat(64);
        long total = 0;
        for (QL l : lines) total += l.receivable();
        main.update("INSERT INTO `" + trade + "`.ord_price_quote (tenant_no, quote_no, entity_no, store_no, currency,"
                + " economics_hash, status, receivable_minor, goods_minor, expires_at)"
                + " VALUES ('MAIN',?,?,?,'TWD',?,'ACTIVE',?,?,UTC_TIMESTAMP(3) + INTERVAL 1 HOUR)",
                quoteNo, id.entityNo(), store, digest, total, total);
        int sort = 0;
        for (QL l : lines) {
            main.update("INSERT INTO `" + trade + "`.ord_price_quote_line (tenant_no, quote_line_no, quote_no,"
                    + " pricing_unit_ref, source_line_no, invoice_line_ref, goods_no, sku_no, line_kind, quantity_start,"
                    + " quantity_end, quantity, unit_price_minor, goods_minor, price_adjustment_minor,"
                    + " activity_discount_minor, coupon_discount_minor, manual_discount_minor, points_discount_minor,"
                    + " waiver_minor, fee_minor, net_minor, tax_minor, receivable_minor, consideration_offset_minor,"
                    + " invoice_base_minor, tax_class, eligibility_snapshot, source_snapshot, sort_order)"
                    + " VALUES ('MAIN',?,?,?,?,?,?,?,?,0,?,?,?,?,0,0,0,0,0,0,0,?,0,?,0,?,'STD','{}','{}',?)",
                    qref(quoteNo, l.no()), quoteNo, uid(16), l.no(), l.no(), "G-" + l.sku(), l.sku(), l.kind(), l.qty(), l.qty(),
                    l.unitPrice(), l.receivable(), l.receivable(), l.receivable(), l.receivable(), sort++);
        }
        return quoteNo;
    }

    Place place(SourceKey key, String mode, String checkNo, String quoteNo, List<Line> lines) {
        List<Line> bound = lines.stream().map(l -> new Line(l.lineKey(), l.skuNo(), l.quantity(), l.uom(), l.lineKind(),
                qref(quoteNo, l.quoteLineRef()))).toList();
        return new Place(id, key, "RETAIL", mode, checkNo, quoteNo, confirmed(quoteNo), null, bound);
    }

    /** 报价行编号全库唯一：测试里的 Q1/Q2 按报价号展开。 */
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

    VisitPort.Scope scope() {
        return new VisitPort.Scope("MAIN", id.entityNo(), store);
    }

    static Line line(String key, String sku, String qty, String kind, String quoteLine) {
        return new Line(key, sku, new BigDecimal(qty), "EA", kind, quoteLine);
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
