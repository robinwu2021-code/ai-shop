package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.numbering.CountingNumbers;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.CashShiftMapper;
import ai.neargo.shop.trade.mapper.CashShiftMapper.Cash;
import ai.neargo.shop.trade.mapper.CashShiftMapper.ShiftRow;
import ai.neargo.shop.trade.mapper.MoneySummaryMapper;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.order.aftersale.AfterSaleRefundSettlement;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.machine.order.OrderStatus;
import ai.neargo.shop.trade.order.mapper.RefundLedgerMapper;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.statemachine.Fired;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Purpose;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.RefundKind;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.service.CashShiftCodes.ShiftStatus;
import ai.neargo.shop.trade.service.CashShiftService.Counter;
import ai.neargo.shop.trade.service.StoreOrderRefundService.AfterSaleRefund;
import ai.neargo.shop.trade.service.StoreTerminalRefundService;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 线上单当面收的现金，售后退出去时进退款人当时的班次（TDD-售后退款走统一退款单 §2.8）。退款服务与订单落帐都是真的，
 * 收款、退款计划、班次合计跑真的 SQL；库存、事件、售后收尾是替身。
 */
class AfterSaleCashShiftTest {

    private static final Instant OPENED = Instant.parse("2026-12-23T00:00:00Z");
    private static final Instant REFUNDED = Instant.parse("2026-12-23T03:00:00Z");
    private static final Instant CLOSED = Instant.parse("2026-12-23T08:00:00Z");

    private JdbcTemplate db;
    private DataSourceTransactionManager manager;
    private SqlSession session;
    private OfflinePaymentMapper payments;
    private final OrdSubOrder order = order("SO1", 2000);

    @BeforeEach
    void open() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:after_sale_cash_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(ds);
        manager = new DataSourceTransactionManager(ds);
        db.execute("CREATE TABLE ord_payment(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32),"
                + "entity_no VARCHAR(32),store_no VARCHAR(32),record_no VARCHAR(32),amount_minor BIGINT,currency CHAR(3),"
                + "method VARCHAR(16),pay_group_no VARCHAR(32),store_order_no VARCHAR(32),biz_type VARCHAR(16),"
                + "biz_no VARCHAR(32),source VARCHAR(16),purpose VARCHAR(16),status VARCHAR(10),pay_order_no VARCHAR(32),"
                + "pay_channel VARCHAR(16),refund_no VARCHAR(32),request_key VARCHAR(64),corrects_record_no VARCHAR(32),"
                + "note VARCHAR(400),exception_reason VARCHAR(32),offline_request_hash CHAR(64),"
                + "received_at DATETIME(3),recorded_by VARCHAR(32),cash_shift_no VARCHAR(32),deleted INT DEFAULT 0,created_at DATETIME(3),"
                + "UNIQUE(entity_no,source,request_key))");
        db.execute("CREATE TABLE ord_store_order(tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),"
                + "store_order_no VARCHAR(32),pay_group_no VARCHAR(32),pay_amount BIGINT,order_channel VARCHAR(16),"
                + "order_kind VARCHAR(16))");
        db.execute("CREATE TABLE ord_terminal_payment(tenant_no VARCHAR(32),pay_order_no VARCHAR(32),"
                + "attempt_no VARCHAR(32),terminal_no VARCHAR(32),card_brand VARCHAR(16),card_masked VARCHAR(32))");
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
        session = new SqlSessionFactoryBuilder().build(config).openSession(true);
        payments = session.getMapper(OfflinePaymentMapper.class);
    }

    @AfterEach
    void close() {
        session.close();
    }

    /** 收 20 元、整单退：退的人的班次应有现金减 20，收的人的班次不动；存 UTC，不看 JVM 时区 */
    @ParameterizedTest
    @ValueSource(strings = {"UTC", "+08:00", "-09:00"})
    void theRefundCountsInTheShiftOfWhoeverHandsItBack(String jvm) {
        received("CASH", 2000);

        refund(order, "SRX1", 2000, jvm);

        assertThat(cashOf("U1")).as("收款人").isEqualTo(new Cash(2000, 0));
        assertThat(cashOf("U2")).as("退款人").isEqualTo(new Cash(0, 2000));
        assertThat(db.queryForMap("SELECT amount_minor,method,source,purpose,note,corrects_record_no,recorded_by,"
                + "received_at FROM ord_payment WHERE amount_minor<0")).containsEntry("amount_minor", -2000L)
                .containsEntry("method", "CASH").containsEntry("source", Source.OFFLINE)
                .containsEntry("purpose", Purpose.REFUND).containsEntry("note", RefundKind.CASH)
                .containsEntry("corrects_record_no", "R1").containsEntry("recorded_by", "U2")
                .containsEntry("received_at", Timestamp.valueOf(utc(REFUNDED)));
        assertThat(state("SRX1")).isEqualTo("SUCCEEDED");
        assertThat(order.getStatus()).as("退完转已退款").isEqualTo(OrdSubOrder.REFUNDED);
    }

    /** 与柜台现金退款一样：退款人没有开着的班，照记，班次号空着，等日结列进未归班现金 */
    @Test
    void withoutAnOpenShiftItIsStillBooked() {
        received("CASH", 2000);

        refund(order, "SRX1", 2000, "UTC");

        var later = new ShiftRow("CS2", "D1", LocalDate.of(2026, 12, 23), "POS1", "CS2", "U2", "TWD", ShiftStatus.OPEN,
                utc(CLOSED), null, null, null, null, null);
        assertThat(session.getMapper(CashShiftMapper.class).cash(counter("U2"), later, "TWD", utc(CLOSED.plusSeconds(9999))))
                .isEqualTo(new Cash(0, 0));
        assertThat(db.queryForObject("SELECT COUNT(*) FROM ord_payment WHERE amount_minor<0 AND cash_shift_no IS NULL",
                Integer.class)).isEqualTo(1);
    }

    /** 同一个退款号再执行、断在半路由对账补：只记一次 */
    @Test
    void theSameRefundIsBookedOnce() {
        received("CASH", 2000);
        var service = refund(order, "SRX1", 2000, "UTC");
        db.update("UPDATE ord_refund_obligation SET state='PENDING'");

        service.executePlanned("SO1", "SRX1");

        assertThat(cashOf("U2")).isEqualTo(new Cash(0, 2000));
    }

    /** 分两次退，不超过收的 */
    @Test
    void partialRefundsNeverExceedWhatWasPaid() {
        received("CASH", 2000);

        refund(order, "SRX1", 500, "UTC");
        assertThat(order.getStatus()).isEqualTo(OrdSubOrder.WAIT_FULFILL);
        refund(order, "SRX2", 1600, "UTC");
        assertThat(state("SRX2")).isEqualTo("FAILED");
        refund(order, "SRX3", 1500, "UTC");

        assertThat(cashOf("U2")).isEqualTo(new Cash(0, 2000));
        assertThat(order.getStatus()).isEqualTo(OrdSubOrder.REFUNDED);
    }

    /** 一笔付款盖两张订单：收款行挂在第一张上，另一张也退得了，各退各的 */
    @Test
    void aSharedPaymentRefundsEachOrderUpToItsOwnShare() {
        var second = order("SO2", 1000);
        received("CASH", 3000);

        refund(second, "SRX1", 1500, "UTC");
        assertThat(state("SRX1")).isEqualTo("FAILED");
        refund(second, "SRX2", 1000, "UTC");
        refund(order, "SRX3", 2000, "UTC");

        assertThat(cashOf("U2")).isEqualTo(new Cash(0, 3000));
        assertThat(second.getStatus()).isEqualTo(OrdSubOrder.REFUNDED);
        assertThat(order.getStatus()).isEqualTo(OrdSubOrder.REFUNDED);
    }

    /** 转账确认的线上单不当现金退 */
    @Test
    void aTransferIsNotRefundedInCash() {
        received("TRANSFER", 2000);

        refund(order, "SRX1", 2000, "UTC");

        assertThat(state("SRX1")).isEqualTo("FAILED");
        assertThat(cashOf("U2")).isEqualTo(new Cash(0, 0));
    }

    /** 收款统计里算现金的退款，一笔 */
    @Test
    void theMoneySummaryShowsItAsACashRefund() {
        received("CASH", 2000);
        refund(order, "SRX1", 2000, "UTC");

        var day = LocalDate.of(2026, 12, 23);
        var calendar = new BusinessCalendar(ZoneId.of("Asia/Taipei"), Clock.fixed(REFUNDED, ZoneOffset.UTC), ZoneOffset.UTC);
        assertThat(session.getMapper(MoneySummaryMapper.class).payments("E1", null, calendar.range(day, day)))
                .singleElement().satisfies(m -> {
                    assertThat(m.method()).isEqualTo("CASH");
                    assertThat(m.collectedMinor()).isEqualTo(2000);
                    assertThat(m.refundedMinor()).isEqualTo(2000);
                });
    }

    // ------------------------------------------------------------------ 夹具

    private void received(String method, long amount) {
        db.update("INSERT INTO ord_store_order(entity_no,store_order_no,pay_group_no,pay_amount,order_channel,order_kind)"
                + " VALUES('E1','SO1','PG1',2000,'ONLINE','NORMAL'),('E1','SO2','PG1',1000,'ONLINE','NORMAL')");
        payments.insertGroupOffline("E1", "S1", "R1", amount, "TWD", method, "PG1", "SO1", "U1",
                utc(OPENED.plusSeconds(60)));
    }

    /** 店员 U2 同意售后，退这么多 */
    private StoreOrderRefundServiceImpl refund(OrdSubOrder target, String refundNo, long amount, String jvm) {
        var orders = mock(TradeMappers.SubOrderMapper.class);
        when(orders.selectOne(any())).thenReturn(target);
        when(orders.update(any(), any())).thenReturn(1);
        var plans = session.getMapper(StoreOrderRefundMapper.class);
        var service = new StoreOrderRefundServiceImpl(orders, payments, plans,
                mock(TradeMappers.OrderItemMapper.class), mock(RefundLedgerMapper.class), settlement(orders, target),
                none(StoreTerminalRefundService.class), none(CollectionRefundPort.class), mock(ServiceLineRefunds.class),
                CashStepsFixture.taiwan(), manager, new StaticListableBeanFactory(java.util.Map.of("clock",
                        Clock.fixed(REFUNDED, ZoneId.of(jvm)))).getBeanProvider(Clock.class));
        service.planAfterSale(target, new AfterSaleRefund(refundNo, "AS1", amount, "M1", "U2"));
        service.executePlanned(target.getStoreOrderNo(), refundNo);
        return service;
    }

    private StoreOrderSettlementServiceImpl settlement(TradeMappers.SubOrderMapper orders, OrdSubOrder target) {
        var writer = mock(TradeStatusWriter.class);
        when(writer.order(any(), eq(OrderEvent.FULLY_REFUNDED), any(), any(), any(), any())).thenAnswer(call -> {
            target.setStatus(OrdSubOrder.REFUNDED);
            return new Fired<>(OrderStatus.WAIT_FULFILL, OrderStatus.REFUNDED, OrderEvent.FULLY_REFUNDED, Actor.SYSTEM,
                    List.of());
        });
        var afterSales = mock(AfterSaleRefundSettlement.class);
        when(afterSales.owns(any(), anyString())).thenReturn(true);
        var service = new StoreOrderSettlementServiceImpl(mock(TradeMappers.OrderMapper.class), orders, payments,
                mock(EventPublisher.class), none(PaidCollectionPort.class), none(InvoicePort.class), manager);
        service.setSequenceNumbers(new CountingNumbers());
        service.setStatusWriter(writer);
        service.setAfterSales(afterSales);
        ReflectionTestUtils.setField(service, "refundPlans", mock(StoreOrderRefundMapper.class));
        return service;
    }

    private OrdSubOrder order(String no, long payAmount) {
        var row = new OrdSubOrder();
        row.setId(1L);
        row.setStoreOrderNo(no);
        row.setPayGroupNo("PG1");
        row.setEntityNo("E1");
        row.setStoreNo("S1");
        row.setCaller(StoreOrderValues.Caller.RETAIL);
        row.setAdmissionKind(StoreOrderValues.Admission.LEGACY_FUNDED);
        row.setCurrency("TWD");
        row.setStatus(OrdSubOrder.WAIT_FULFILL);
        row.setPayAmount(payAmount);
        row.setRefundedMinor(0L);
        return row;
    }

    private Cash cashOf(String cashier) {
        var shift = new ShiftRow("CS-" + cashier, "D1", LocalDate.of(2026, 12, 23), "POS1", "CS-" + cashier, cashier,
                "TWD", ShiftStatus.OPEN, utc(OPENED), null, null, null, null, null);
        return session.getMapper(CashShiftMapper.class).cash(counter(cashier), shift, "TWD", utc(CLOSED));
    }

    private String state(String refundNo) {
        return db.queryForObject("SELECT state FROM ord_refund_obligation WHERE execution_no=?", String.class, refundNo);
    }

    private static Counter counter(String cashier) {
        return new Counter("E1", "S1", cashier, false);
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private static <T> ObjectProvider<T> none(Class<T> type) {
        return new StaticListableBeanFactory().getBeanProvider(type);
    }
}
