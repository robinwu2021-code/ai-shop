package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.trade.mapper.MoneySummaryMapper;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Purpose;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.RefundKind;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Status;
import ai.neargo.shop.trade.service.MoneySummaryService.Money;
import ai.neargo.shop.trade.support.StoreCalendars;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 同一批收款，写入与汇总的 JVM 不管在哪个时区，「门店今天」的汇总都一样（TDD-汇总切日不随时区变 AC1、AC2）。
 *
 * <p>JVM 时区显式传给日历，不改进程的默认时区。实收时间一律存 UTC；结帐时间、建行时间存 JVM 时区。每种都放一笔当天的、
 * 一笔前一天 23 点多的，后者金额大得多，算进来一眼看得出。
 */
class MoneySummaryDayBoundaryTest {

    private static final String ENTITY = "E1";
    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    /** 台北 12-04 23:59:59 */
    private static final Instant NOW = Instant.parse("2026-12-04T15:59:59Z");
    /** 台北 12-03 23:30，不是今天 */
    private static final Instant YESTERDAY = Instant.parse("2026-12-03T15:30:00Z");
    /** 台北 12-04 00:30 */
    private static final Instant EARLY = Instant.parse("2026-12-03T16:30:00Z");
    /** 台北 12-04 23:30 */
    private static final Instant LATE = Instant.parse("2026-12-04T15:30:00Z");

    private JdbcTemplate db;
    private SqlSession session;
    private MoneySummaryMapper mapper;
    private ZoneId jvm;

    @AfterEach
    void close() {
        if (session != null) session.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "+04:00", "+08:00", "Pacific/Auckland"})
    void todayAddsUpTheSameWhateverZoneTheJvmRunsIn(String zone) {
        open(zone);
        payment(Source.OFFLINE, Purpose.PAY, "CASH", null, 100, utc(EARLY));
        payment(Source.OFFLINE, Purpose.PAY, "CASH", null, 200, utc(LATE));
        payment(Source.OFFLINE, Purpose.PAY, "CASH", null, 100_000, utc(YESTERDAY));
        payment(Source.OFFLINE, Purpose.PAY, "CASH", null, -40, utc(EARLY));
        payment(Source.OFFLINE, Purpose.PAY, "CASH", null, -40_000, utc(YESTERDAY));
        payment(Source.OFFLINE, Purpose.REFUND, "CASH", null, -30, utc(EARLY));
        payment(Source.OFFLINE, Purpose.REFUND, "CASH", null, -30_000, utc(YESTERDAY));
        payment(Source.STORE_COLLECT, Purpose.PAY, "CARD", null, 500, utc(EARLY));
        payment(Source.STORE_COLLECT, Purpose.PAY, "CARD", null, 700, utc(LATE));
        payment(Source.STORE_COLLECT, Purpose.PAY, "CARD", null, 500_000, utc(YESTERDAY));
        payment(Source.STORE_COLLECT, Purpose.REFUND, "CARD", null, -50, utc(LATE));
        payment(Source.OFFLINE, Purpose.PAY, "TRANSFER", "SV_RECHARGE", 60, utc(LATE));
        payment(Source.OFFLINE, Purpose.PAY, "TRANSFER", "SV_RECHARGE", 60_000, utc(YESTERDAY));
        payment(Source.OFFLINE, Purpose.PAY, "OTHER", "ORDER", 80, utc(EARLY));
        payment(Source.OFFLINE, Purpose.PAY, "OTHER", "ORDER", 80_000, utc(YESTERDAY));
        // 旧行没写实收时间，用建行时间
        legacyPayment("WECHAT", 9, local(EARLY));
        legacyPayment("WECHAT", 9_000, local(YESTERDAY));

        var money = summary(null, null).money();

        assertThat(money).extracting(Money::method, Money::collectedMinor, Money::refundedMinor, Money::refundedCount)
                .containsExactlyInAnyOrder(row("CASH", 300, 70, 2), row("CARD", 1200, 50, 1),
                        row("SV_RECHARGE", 60, 0, 0), row("OTHER", 80, 0, 0), row("WECHAT", 9, 0, 0));
        assertThat(summary(null, null).totals()).singleElement().satisfies(t -> {
            assertThat(t.collectedMinor()).isEqualTo(1649);
            assertThat(t.refundedMinor()).isEqualTo(120);
            assertThat(t.refundedCount()).isEqualTo(3);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "+04:00", "+08:00", "Pacific/Auckland"})
    void aGivenDateIsTheStoresDayForOrdersAndOnlineRefundsToo(String zone) {
        open(zone);
        order("SO1", "STORE", 1000, local(EARLY));
        order("SO2", "STORE", 1_000_000, local(YESTERDAY));
        order("SO3", "ONLINE", 2000, local(LATE));
        db.update("INSERT INTO ord_after_sale VALUES('AS1','SO3',150,?,0)", EARLY.toEpochMilli());
        db.update("INSERT INTO ord_after_sale VALUES('AS2','SO3',150000,?,0)", YESTERDAY.toEpochMilli());

        var day = LocalDate.of(2026, 12, 4);
        var today = summary(day, day);
        var before = summary(day.minusDays(1), day.minusDays(1));

        assertThat(today.totals()).singleElement().satisfies(t -> {
            assertThat(t.soldMinor()).isEqualTo(3000);
            assertThat(t.refundedMinor()).isEqualTo(150);
            assertThat(t.refundedCount()).isEqualTo(1);
            assertThat(t.discountMinor()).isEqualTo(300);
        });
        assertThat(before.totals()).singleElement().satisfies(t -> {
            assertThat(t.soldMinor()).isEqualTo(1_000_000);
            assertThat(t.refundedMinor()).isEqualTo(150_000);
        });
    }

    /** 线上收款记下实际付款方式之后，汇总仍归在「线上」一行：退款行没有方式，拆开就会收在一行、退在另一行 */
    @Test
    void onlinePaymentsStayOnOneLineWhateverTheMethod() {
        open("UTC");
        payment(Source.ONLINE, Purpose.PAY, "LINE_PAY", null, 500, utc(LATE));
        payment(Source.ONLINE, Purpose.PAY, null, null, 300, utc(LATE));
        payment(Source.ONLINE, Purpose.REFUND, null, null, -200, utc(LATE));

        assertThat(summary(null, null).money())
                .extracting(Money::method, Money::collectedMinor, Money::refundedMinor, Money::refundedCount)
                .containsExactly(row("ONLINE", 800, 200, 1));
    }

    /** 退回多收的钱不是订单退款，不算进退款笔数 */
    @Test
    void givingBackAnExtraPaymentIsNotARefund() {
        open("UTC");
        payment(Source.STORE_COLLECT, Purpose.REFUND, "CARD", null, -50, utc(LATE));
        db.update("UPDATE ord_payment SET note=?", RefundKind.RETURN);

        assertThat(summary(null, null).totals()).singleElement().satisfies(t -> {
            assertThat(t.returnedMinor()).isEqualTo(50);
            assertThat(t.refundedCount()).isZero();
        });
    }

    /** 日报、商品榜的退款：取哪些行、每行算在哪天，都与 JVM 时区无关 */
    @ParameterizedTest
    @ValueSource(strings = {"UTC", "+04:00", "+08:00", "Pacific/Auckland"})
    void storeRefundsLandOnTheSameDayWhateverZoneTheJvmRunsIn(String zone) {
        open(zone);
        payment(Source.OFFLINE, Purpose.PAY, "CASH", null, -1, utc(YESTERDAY));
        payment(Source.OFFLINE, Purpose.PAY, "CASH", null, -2, utc(EARLY));
        payment(Source.OFFLINE, Purpose.PAY, "CASH", null, -4, utc(LATE));
        payment(Source.OFFLINE, Purpose.REFUND, "CASH", null, -10, utc(YESTERDAY));
        payment(Source.OFFLINE, Purpose.REFUND, "CASH", null, -20, utc(EARLY));
        payment(Source.STORE_COLLECT, Purpose.REFUND, "CARD", null, -40, utc(LATE));
        var day = LocalDate.of(2026, 12, 4);

        assertThat(refundsByDay(day, day)).isEqualTo(Map.of(day, 66L));
        assertThat(refundsByDay(day.minusDays(1), day)).isEqualTo(Map.of(day.minusDays(1), 11L, day, 66L));
    }

    // ------------------------------------------------------------------ 夹具

    private Map<LocalDate, Long> refundsByDay(LocalDate from, LocalDate to) {
        var calendar = calendar();
        return mapper.storeRefunds(calendar.range(from, to)).stream().collect(Collectors.groupingBy(
                r -> r.day(calendar), Collectors.summingLong(MoneySummaryMapper.StoreRefund::amountMinor)));
    }

    private void open(String zone) {
        jvm = ZoneId.of(zone);
        var ds = new DriverManagerDataSource("jdbc:h2:mem:money_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE ord_payment(tenant_no VARCHAR(32),entity_no VARCHAR(32),store_no VARCHAR(32),"
                + "store_order_no VARCHAR(32),amount_minor BIGINT,currency CHAR(3),method VARCHAR(16),"
                + "biz_type VARCHAR(16),source VARCHAR(16),purpose VARCHAR(16),note VARCHAR(400),"
                + "received_at DATETIME(3),status VARCHAR(10),created_at DATETIME(3),deleted INT)");
        db.execute("CREATE TABLE ord_store_order(tenant_no VARCHAR(32),entity_no VARCHAR(32),store_no VARCHAR(32),"
                + "store_order_no VARCHAR(32),order_channel VARCHAR(16),order_kind VARCHAR(16),currency CHAR(3),"
                + "pay_amount BIGINT,discount_amount BIGINT,status VARCHAR(16),checkout_at DATETIME(3),deleted INT)");
        db.execute("CREATE TABLE ord_after_sale(after_sale_no VARCHAR(32),store_order_no VARCHAR(32),"
                + "refund_minor BIGINT,refunded_at BIGINT,deleted INT)");
        db.execute("CREATE TABLE ord_refund_obligation(tenant_no VARCHAR(32),after_sale_no VARCHAR(32),"
                + "store_order_no VARCHAR(32),kind VARCHAR(24),amount_minor BIGINT,deleted INT)");
        var config = new Configuration(new Environment("t", new JdbcTransactionFactory(), ds));
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(MoneySummaryMapper.class);
        session = new SqlSessionFactoryBuilder().build(config).openSession(true);
        mapper = session.getMapper(MoneySummaryMapper.class);
    }

    private ai.neargo.shop.trade.service.MoneySummaryService.Summary summary(LocalDate from, LocalDate to) {
        session.clearCache();
        var calendars = mock(StoreCalendars.class);
        when(calendars.of(ENTITY)).thenReturn(calendar());
        return new MoneySummaryServiceImpl(mapper, calendars).summary(ENTITY, List.of("S1"), from, to);
    }

    private BusinessCalendar calendar() {
        return new BusinessCalendar(TAIPEI, Clock.fixed(NOW, ZoneOffset.UTC), jvm);
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    /** 写入点用 {@code LocalDateTime.now()} 或按 JVM 时区换算 */
    private LocalDateTime local(Instant at) {
        return LocalDateTime.ofInstant(at, jvm);
    }

    private static org.assertj.core.groups.Tuple row(String method, long collected, long refunded, long count) {
        return org.assertj.core.groups.Tuple.tuple(method, collected, refunded, count);
    }

    private void payment(String source, String purpose, String method, String bizType, long amount, LocalDateTime at) {
        db.update("INSERT INTO ord_payment VALUES('MAIN',?,'S1',NULL,?,'TWD',?,?,?,?,?,?,?,?,0)", ENTITY, amount,
                method, bizType, source, purpose, Purpose.REFUND.equals(purpose) ? RefundKind.REFUND : null, at,
                Status.CONFIRMED, at);
    }

    private void legacyPayment(String method, long amount, LocalDateTime createdAt) {
        db.update("INSERT INTO ord_payment VALUES('MAIN',?,'S1',NULL,?,'TWD',?,NULL,?,?,NULL,NULL,?,?,0)", ENTITY,
                amount, method, Source.STORE_COLLECT, Purpose.PAY, Status.CONFIRMED, createdAt);
    }

    private void order(String no, String channel, long amount, LocalDateTime checkoutAt) {
        db.update("INSERT INTO ord_store_order VALUES('MAIN',?,'S1',?,?,'SALE','TWD',?,?,'COMPLETED',?,0)", ENTITY, no,
                channel, amount, amount / 10, checkoutAt);
    }
}
