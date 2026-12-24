package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.CashShiftMapper;
import ai.neargo.shop.trade.mapper.CashShiftMapper.Cash;
import ai.neargo.shop.trade.mapper.CashShiftMapper.ShiftRow;
import ai.neargo.shop.trade.mapper.MoneySummaryMapper;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.OpsStoreOrderMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.order.mapper.RefundLedgerMapper;
import ai.neargo.shop.trade.order.mapper.StoreRefundReceiptMapper;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Purpose;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.RefundKind;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Status;
import ai.neargo.shop.trade.payment.OrderPaymentTimes;
import ai.neargo.shop.trade.service.CashShiftCodes.ShiftStatus;
import ai.neargo.shop.trade.service.CashShiftService.Counter;
import ai.neargo.shop.trade.service.OrderPageQueryService;
import ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd;
import ai.neargo.shop.trade.service.StoreOrderRefundService.Scope;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService.OrderRefund;
import ai.neargo.shop.trade.service.StoreTerminalRefundService;
import ai.neargo.shop.trade.support.StoreCalendars;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 柜台现金退款归到退款那一刻的班次与日期，与 JVM 时区无关（TDD-汇总切日不随时区变 §2.5）。
 *
 * <p>退款由真的退款服务定计划并执行，写入与按班次合计都跑真的 SQL；订单落帐是替身，只替它写那一行。
 * JVM 时区由注入的时钟带进去，不改进程的默认时区。
 */
class CashRefundShiftTest {

    private static final Counter COUNTER = new Counter("E1", "S1", "U1", false);
    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    /** 台北 12-04 早班 08:00–16:00 */
    private static final Instant OPENED = Instant.parse("2026-12-04T00:00:00Z");
    private static final Instant CLOSED = Instant.parse("2026-12-04T08:00:00Z");
    /** 台北 12-04 15:00，早班交班前一小时 */
    private static final Instant REFUNDED = Instant.parse("2026-12-04T07:00:00Z");

    private JdbcTemplate db;
    private DataSourceTransactionManager manager;
    private SqlSession session;

    @AfterEach
    void close() {
        if (session != null) session.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "+04:00", "+08:00", "-09:00", "Pacific/Auckland"})
    void aCashRefundBelongsToTheShiftItWasPaidOutIn(String jvm) {
        open();

        refundCash(Clock.fixed(REFUNDED, ZoneId.of(jvm)));

        var shifts = session.getMapper(CashShiftMapper.class);
        assertThat(shifts.cash(COUNTER, shift("CS-DAY", OPENED), "TWD", utc(CLOSED))).as("早班")
                .isEqualTo(new Cash(0, 300));
        assertThat(shifts.cash(COUNTER, shift("CS-NIGHT", CLOSED), "TWD", utc(CLOSED.plusSeconds(8 * 3600))))
                .as("晚班").isEqualTo(new Cash(0, 0));
        assertThat(shifts.cash(COUNTER, shift("CS-EARLIER", OPENED.minusSeconds(8 * 3600)), "TWD", utc(OPENED)))
                .as("前一班").isEqualTo(new Cash(0, 0));
    }

    /** 写入与金额汇总、日报说的是同一个存法 */
    @ParameterizedTest
    @ValueSource(strings = {"UTC", "+04:00", "+08:00", "-09:00", "Pacific/Auckland"})
    void theSummaryPutsItOnTheSameDay(String jvm) {
        open();

        refundCash(Clock.fixed(REFUNDED, ZoneId.of(jvm)));

        var calendar = new BusinessCalendar(TAIPEI, Clock.fixed(REFUNDED, ZoneOffset.UTC), ZoneId.of(jvm));
        var day = LocalDate.of(2026, 12, 4);
        assertThat(session.getMapper(MoneySummaryMapper.class).storeRefunds(calendar.range(day, day))).singleElement()
                .satisfies(r -> {
                    assertThat(r.amountMinor()).isEqualTo(300);
                    assertThat(r.day(calendar)).isEqualTo(day);
                });
    }

    /** 退款小票上的退款时间也从这一行读 */
    @ParameterizedTest
    @ValueSource(strings = {"UTC", "+08:00", "-09:00"})
    void theRefundReceiptReadsTheSameMoment(String jvm) {
        open();

        refundCash(Clock.fixed(REFUNDED, ZoneId.of(jvm)));

        String refundNo = db.queryForObject("SELECT request_key FROM ord_payment WHERE amount_minor<0", String.class);
        var row = session.getMapper(StoreRefundReceiptMapper.class).refundRow("MAIN", "E1", "SO1", refundNo);
        assertThat(OrderPaymentTimes.instant(row.receivedAt())).isEqualTo(REFUNDED);
    }

    /** 运营端订单详情的收款记录 */
    @Test
    void theOpsDetailShowsTheSameMoment() {
        var order = new OrdSubOrder();
        order.setStoreOrderNo("SO1");
        order.setCreatedAt(LocalDateTime.of(2026, 12, 4, 7, 0));
        var orders = mock(TradeMappers.SubOrderMapper.class);
        when(orders.selectOne(any())).thenReturn(order);
        var details = mock(OpsStoreOrderMapper.class);
        when(details.payments("SO1")).thenReturn(List.of(
                Map.of("record_no", "R2", "received_at", utc(REFUNDED))));
        var service = new OrderPageQueryServiceImpl(orders, mock(TradeMappers.OrderItemMapper.class),
                mock(TerminalPaymentMapper.class), mock(StoreOrderRefundMapper.class), details,
                mock(StoreCalendars.class), mock(OrderLineDelivery.class),
                mock(ai.neargo.shop.trade.service.PaymentExceptionNotices.class), null);

        assertThat(service.opsDetail("SO1").payments()).extracting(OrderPageQueryService.OpsPayment::receivedAt)
                .containsExactly(REFUNDED.toEpochMilli());
    }

    /** 转账、外接刷卡机、其他当面退：记法与现金相同，方式沿用原收款；钱箱里没动过钱（TDD-线下非现金收款的退款 AC6、AC9） */
    @ParameterizedTest
    @ValueSource(strings = {"TRANSFER", "CARD", "OTHER"})
    void aNonCashRefundIsBookedLikeCashButStaysOutOfTheShift(String method) {
        open();

        refund(Clock.fixed(REFUNDED, ZoneId.of("+08:00")), method);

        assertThat(db.queryForMap("SELECT amount_minor,method,source,purpose,note,corrects_record_no,received_at"
                + " FROM ord_payment WHERE amount_minor<0")).containsEntry("amount_minor", -300L).containsEntry("method", method)
                .containsEntry("source", Source.OFFLINE).containsEntry("purpose", Purpose.REFUND)
                .containsEntry("note", RefundKind.EXTERNAL).containsEntry("corrects_record_no", "R1")
                .containsEntry("received_at", Timestamp.valueOf(utc(REFUNDED)));
        assertThat(session.getMapper(CashShiftMapper.class).cash(COUNTER, shift("CS-DAY", OPENED), "TWD", utc(CLOSED)))
                .as("应有现金不变").isEqualTo(new Cash(0, 0));
        var day = LocalDate.of(2026, 12, 4);
        var calendar = new BusinessCalendar(TAIPEI, Clock.fixed(REFUNDED, ZoneOffset.UTC), ZoneOffset.UTC);
        assertThat(session.getMapper(MoneySummaryMapper.class).payments("E1", null, calendar.range(day, day)))
                .as("收款统计").singleElement().satisfies(m -> {
                    assertThat(m.method()).isEqualTo(method);
                    assertThat(m.refundedMinor()).isEqualTo(300);
                });
    }

    // ------------------------------------------------------------------ 夹具

    private void refundCash(Clock clock) {
        refund(clock, "CASH");
    }

    /** 退前一天收的那一笔 */
    private void refund(Clock clock, String method) {
        db.update("INSERT INTO ord_payment(tenant_no,entity_no,store_no,record_no,amount_minor,currency,method,"
                + "store_order_no,source,purpose,status,received_at) VALUES('MAIN','E1','S1','R1',300,'TWD',?,'SO1',"
                + "?,?,?,?)", method, Source.OFFLINE, Purpose.PAY, Status.CONFIRMED, utc(OPENED.minusSeconds(86400)));
        var order = new OrdSubOrder();
        order.setStoreOrderNo("SO1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setCurrency("TWD");
        order.setStatus(OrdSubOrder.COMPLETED);
        var orders = mock(TradeMappers.SubOrderMapper.class);
        when(orders.selectOne(any())).thenReturn(order);
        var payments = mock(OfflinePaymentMapper.class);
        when(payments.refundSources("SO1")).thenReturn(List.of(Map.of("record_no", "R1", "source", Source.OFFLINE,
                "method", method, "amount_minor", 300L, "refunded_minor", 0L, "terminal", 0)));
        var booked = mock(StoreOrderSettlementService.class);
        when(booked.recordOrderRefund(any())).thenAnswer(call -> {
            OrderRefund r = call.getArgument(0);
            return session.getMapper(OfflinePaymentMapper.class).insertOrderRefund("E1", "S1", "R2", -r.refundMinor(),
                    "TWD", r.method(), r.subOrderNo(), r.source(), null, r.payChannel(), r.requestKey(),
                    r.correctsRecordNo(), r.kind(), r.refundedAt(), r.operator()) == 1;
        });
        var service = new StoreOrderRefundServiceImpl(orders, payments, session.getMapper(StoreOrderRefundMapper.class),
                mock(TradeMappers.OrderItemMapper.class), mock(RefundLedgerMapper.class), booked,
                provider((StoreTerminalRefundService) null), provider((CollectionRefundPort) null),
                mock(ServiceLineRefunds.class), CashStepsFixture.taiwan(), manager, provider(clock));
        var scope = new Scope("E1", "S1", "U1", true, true, true, true);
        service.refund(scope, new RefundCmd("SO1", 300L, "退", "K1"));
        // 同一个请求号再送：不再记
        assertThat(service.refund(scope, new RefundCmd("SO1", 300L, "退", "K1")).replayed()).isTrue();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM ord_payment WHERE amount_minor<0", Integer.class)).isEqualTo(1);
    }

    private void open() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:cash_refund_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(ds);
        manager = new DataSourceTransactionManager(ds);
        db.execute("CREATE TABLE ord_payment(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32),entity_no VARCHAR(32),store_no VARCHAR(32),"
                + "record_no VARCHAR(32),amount_minor BIGINT,currency CHAR(3),method VARCHAR(16),"
                + "store_order_no VARCHAR(32),biz_type VARCHAR(16),biz_no VARCHAR(32),source VARCHAR(16),"
                + "purpose VARCHAR(16),status VARCHAR(10),pay_order_no VARCHAR(32),pay_channel VARCHAR(16),"
                + "refund_no VARCHAR(32),request_key VARCHAR(64),corrects_record_no VARCHAR(32),note VARCHAR(400),"
                + "received_at DATETIME(3),recorded_by VARCHAR(32),cash_shift_no VARCHAR(32),deleted INT DEFAULT 0,"
                + "created_at DATETIME(3))");
        db.execute("CREATE TABLE ord_store_order(store_order_no VARCHAR(32),order_channel VARCHAR(16),"
                + "order_kind VARCHAR(16))");
        db.execute("CREATE TABLE ord_terminal_refund(tenant_no VARCHAR(32),refund_attempt_no VARCHAR(32),"
                + "status VARCHAR(16))");
        db.execute("CREATE TABLE ord_refund_obligation(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32),"
                + "execution_no VARCHAR(32),after_sale_no VARCHAR(32),store_order_no VARCHAR(32),kind VARCHAR(24),"
                + "source_no VARCHAR(32),currency VARCHAR(8),amount_minor BIGINT,payload_json VARCHAR(400),"
                + "state VARCHAR(10),authority_proof VARCHAR(128),result_json VARCHAR(400),error_code VARCHAR(128),"
                + "attempt_count BIGINT DEFAULT 0,last_attempt_at BIGINT,next_attempt_at BIGINT DEFAULT 0,"
                + "finished_at BIGINT,deleted INT DEFAULT 0,version BIGINT DEFAULT 0,created_by VARCHAR(64),"
                + "input_hash CHAR(64))");
        var config = new Configuration(new Environment("t", new JdbcTransactionFactory(), ds));
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(CashShiftMapper.class);
        config.addMapper(MoneySummaryMapper.class);
        config.addMapper(OfflinePaymentMapper.class);
        config.addMapper(StoreOrderRefundMapper.class);
        config.addMapper(StoreRefundReceiptMapper.class);
        session = new SqlSessionFactoryBuilder().build(config).openSession(true);
    }

    private static ShiftRow shift(String no, Instant openedAt) {
        return new ShiftRow(no, "D1", LocalDate.of(2026, 12, 4), "POS1", no, "U1", "TWD", ShiftStatus.OPEN,
                utc(openedAt), null, null, null, null, null);
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    /** {@code value} 为空 = 没有这个 Bean */
    private static <T> ObjectProvider<T> provider(T value) {
        return new ObjectProvider<>() {
            @Override
            public T getObject() {
                return value;
            }

            @Override
            public T getIfAvailable() {
                return value;
            }
        };
    }
}
