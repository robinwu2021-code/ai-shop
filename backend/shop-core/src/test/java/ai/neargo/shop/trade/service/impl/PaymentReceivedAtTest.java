package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.numbering.CountingNumbers;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.settle.StoreTerminalPaymentPort;
import ai.neargo.shop.spi.trade.PaymentPort;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort.Outcome;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort.RefundFacts;
import ai.neargo.shop.store.entity.OrdPayGroup;
import ai.neargo.shop.store.entity.OrdPayment;
import ai.neargo.shop.store.entity.OrdStoreOrder;
import ai.neargo.shop.store.entity.OrdTerminalPayment;
import ai.neargo.shop.store.mapper.FulfillmentMappers;
import ai.neargo.shop.store.mapper.OrderMappers;
import ai.neargo.shop.store.mapper.PaymentMappers;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.store.mapper.QuoteMappers;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper.AbnormalPayment;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.AbnormalReason;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.payment.port.PaymentPortImpl;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService.TerminalRefund;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 每个写 {@code ord_payment.received_at} 的地方都写 UTC（TDD-汇总切日不随时区变 §2.6）。现金退款在 {@link CashRefundShiftTest}，
 * 晚到款退回与退款推送在 shop-app 的 paybridge 测试里。
 *
 * <p>带时钟的用固定在 +08:00 的时钟；没有时钟的取 JVM 默认时区，JVM 就在 UTC 时分不出对错，要换个时区跑。
 */
class PaymentReceivedAtTest {

    private static final Instant AT = Instant.parse("2026-12-04T07:00:00Z");
    private static final LocalDateTime AT_UTC = LocalDateTime.of(2026, 12, 4, 7, 0);
    private static final Clock TAIPEI = Clock.fixed(AT, ZoneOffset.ofHours(8));

    private final OfflinePaymentMapper payments = mock(OfflinePaymentMapper.class);
    private final TradeMappers.SubOrderMapper orders = mock(TradeMappers.SubOrderMapper.class);
    private final StoreOrderSettlementService booked = mock(StoreOrderSettlementService.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final ArgumentCaptor<LocalDateTime> written = ArgumentCaptor.forClass(LocalDateTime.class);
    private final OrdSubOrder order = new OrdSubOrder();

    PaymentReceivedAtTest() {
        for (var entity : List.of(OrdPayGroup.class, OrdPayment.class, OrdStoreOrder.class)) {
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), entity);
        }
        order.setId(1L);
        order.setStoreOrderNo("SO1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setCurrency("TWD");
        order.setStatus(OrdSubOrder.COMPLETED);
        when(orders.selectOne(any())).thenReturn(order);
    }

    /** 收款码、刷卡、储值付款：支付服务给了付款时刻 */
    @Test
    void aCollectionKeepsTheMomentItWasPaid() {
        attach(AT.toEpochMilli());

        assertThat(written.getValue()).isEqualTo(AT_UTC);
    }

    /** 没给付款时刻：按记账这一刻，不留给数据库按它的会话时区填 */
    @Test
    void aCollectionWithoutAPaidTimeIsStampedOnBooking() {
        attach(null);

        assertNow(written.getValue());
    }

    @Test
    void aLateOnlinePaymentIsStampedInUtc() {
        settlement().recordLateOnline("PG1", "PO1", "MALL_ORDER", 1000, "TWD", "ECPAY");

        verify(payments).insertLateOnline(any(), any(), any(), anyLong(), any(), any(), any(), any(), any(), any(),
                written.capture());
        assertNow(written.getValue());
    }

    @Test
    void theSharesOfAnOnlinePaymentAreStampedInUtc() {
        var service = mock(OrderServiceImpl.class, CALLS_REAL_METHODS);
        order.setPayAmount(1000L);
        var subOrders = mock(StoreOrderMapper.class);
        when(subOrders.selectList(any())).thenReturn(List.of(order));
        ReflectionTestUtils.setField(service, "subOrderMapper", subOrders);
        ReflectionTestUtils.setField(service, "payGroupLedger", payments);
        ReflectionTestUtils.setField(service, "numbers", new CountingNumbers());
        var group = new OrdOrder();
        group.setPayGroupNo("PG1");
        group.setCurrency("TWD");
        group.setPayAmount(1000L);

        ReflectionTestUtils.invokeMethod(service, "recordPayGroupShares", group, "PO1", "ECPAY", "LINE_PAY");

        verify(payments).insertPayGroupShare(any(), any(), any(), anyLong(), any(), any(), any(), any(), any(), any(),
                written.capture());
        assertNow(written.getValue());
    }

    @Test
    void thePayGroupReceiptIsStampedInUtc() {
        var group = new OrdPayGroup();
        group.setTenantNo("MAIN");
        group.setPayGroupNo("PG1");
        group.setStatus(OrdSubOrder.WAIT_PAY);
        group.setPayAmount(1000L);
        group.setPayableSealedAt(1L);
        var groups = mock(OrderMappers.PayGroupMapper.class);
        when(groups.selectOne(any())).thenReturn(group);
        when(groups.update(any(), any())).thenReturn(1);
        var rows = mock(PaymentMappers.PaymentMapper.class);

        new PaymentPortImpl(groups, mock(OrderMappers.StoreOrderMapper.class), mock(OrderMappers.ItemMapper.class), rows,
                mock(QuoteMappers.PriceQuoteMapper.class), mock(FulfillmentMappers.FulfillmentUnitMapper.class))
                .record(new PaymentPort.Record(new PaymentPort.Scope("MAIN", "E1", "S1"), "U1", "PG1", "K1",
                        Source.OFFLINE, "CASH", 1000, null, null, null, null));

        var row = ArgumentCaptor.forClass(OrdPayment.class);
        verify(rows).insert(row.capture());
        assertNow(row.getValue().getReceivedAt());
    }

    /** 收款码、付款链接、线上付款原路退；支付服务没给到账时刻就按现在 */
    @ParameterizedTest
    @CsvSource({"STORE_COLLECT,true", "STORE_COLLECT,false", "ONLINE,true", "ONLINE,false"})
    void anOriginalRouteRefundIsStampedInUtc(String source, boolean timed) {
        var result = new CollectionRefundPort.Result("RF1", "SUCCEEDED", timed ? AT.toEpochMilli() : null);
        var leg = Map.<String, Object>of("id", 1L, "amount_minor", 300L, "pay_order_no", "PO1", "pay_source", source,
                "pay_channel", "ECPAY", "source_no", "R1");

        ReflectionTestUtils.invokeMethod(refunds(), "collectionDone", order, leg, result, "U1");

        assertThat(Source.ONLINE.equals(source) ? orderRefundedAt() : collectionRefundedAt()).isEqualTo(AT_UTC);
    }

    @Test
    void aStoredValueRefundIsStampedInUtc() {
        var service = refunds();
        ReflectionTestUtils.setField(service, "storedValue", mock(ai.neargo.shop.spi.marketing.StoredValueReturnPort.class));
        var leg = Map.<String, Object>of("id", 1L, "amount_minor", 300L, "pay_order_no", "SV1", "source_no", "R1");

        ReflectionTestUtils.invokeMethod(service, "returnStoredValue", order, leg, "SRK1", "U1");

        assertThat(orderRefundedAt()).isEqualTo(AT_UTC);
    }

    /** 终端退款，与终端异常收款的整笔退回 */
    @ParameterizedTest
    @CsvSource({"SUCCEEDED,true", "SUCCEEDED,false", "EXCEPTION,true", "EXCEPTION,false"})
    void aTerminalRefundIsStampedInUtc(String attemptStatus, boolean timed) {
        var attempt = new OrdTerminalPayment();
        attempt.setId(1L);
        attempt.setAttemptNo("TPA1");
        attempt.setStoreOrderNo("SO1");
        attempt.setEntityNo("E1");
        attempt.setStoreNo("S1");
        attempt.setPayOrderNo("PO1");
        attempt.setCurrency("TWD");
        attempt.setPaidMinor(1000L);
        attempt.setStatus(attemptStatus);
        var attempts = mock(TerminalPaymentMapper.class);
        when(attempts.selectOne(any())).thenReturn(attempt);
        when(payments.countCollection("PO1")).thenReturn(1L);
        var port = mock(StoreTerminalPaymentPort.class);
        when(port.query(any(), any(), any(), any())).thenReturn(Optional.of(new StoreTerminalPaymentPort.Payment("PO1",
                "TPA1", "SO1", "S1", "SUCCEEDED", 1000, 1000, "TWD", "ECPAY", null, "REFUNDED", null, null, null, 1000L,
                "T1")));
        var service = new StoreTerminalPaymentServiceImpl(attempts, mock(TradeMappers.OrderMapper.class), orders,
                payments, booked, only(StoreTerminalPaymentPort.class, port), CashStepsFixture.taiwan(), manager, TAIPEI,
                Duration.ofMinutes(10));

        var outcome = service.refunded("TPA1", "EV1",
                new RefundFacts("PO1", "RF1", 1000, 1000, "TWD", "REFUND", timed ? AT.toEpochMilli() : null, "U1"));

        assertThat(outcome).isEqualTo(Outcome.APPLIED);
        var refund = ArgumentCaptor.forClass(TerminalRefund.class);
        if (CollectionAttemptStatus.SUCCEEDED.equals(attemptStatus)) {
            verify(booked).recordTerminalRefund(refund.capture());
        } else {
            verify(booked).recordTerminalReturn(refund.capture());
        }
        assertThat(refund.getValue().refundedAt()).isEqualTo(AT_UTC);
    }

    /** 人工退回异常收款：写进去的是 UTC，待办列表读出来还是那一刻 */
    @ParameterizedTest
    @CsvSource({"STORE_COLLECT", "ONLINE"})
    void returningAnAbnormalPaymentIsStampedInUtcAndReadBackAsTheSameMoment(String source) {
        when(payments.abnormalPayments(any(), any(), any(), any(), anyInt())).thenReturn(List.of(abnormal(source)));
        var port = mock(CollectionRefundPort.class);
        var done = new CollectionRefundPort.Result("RF1", "SUCCEEDED", AT.toEpochMilli());
        when(port.refund(any(), any(), any(), anyLong(), any(), any())).thenReturn(done);
        when(port.refundLateOnline(any(), any(), anyLong(), any(), any(), any())).thenReturn(done);
        var service = new AbnormalPaymentServiceImpl(payments, mock(StoreOrderRefundMapper.class), booked,
                only(CollectionRefundPort.class, port));

        service.confirm("E1", "S1", "PO1", "U1");

        if (Source.ONLINE.equals(source)) {
            verify(booked).recordLateOnlineReturn(any(), any(), anyLong(), written.capture(), any());
        } else {
            verify(booked).recordCollectionReturn(any(), any(), anyLong(), written.capture(), any());
        }
        assertThat(written.getValue()).isEqualTo(AT_UTC);
        assertThat(service.list("E1", "S1", false, 10)).singleElement()
                .satisfies(p -> assertThat(p.receivedAt()).isEqualTo(AT.toEpochMilli()));
    }

    /** 收银端订单详情的退款时间不带时区、按服务端本地时间给，改存 UTC 之后给出去的值不变 */
    @Test
    void theTerminalRefundListStillShowsServerLocalTime() {
        when(payments.orderRefunds("E1", "SO1")).thenReturn(List.of(Map.of("refund_no", "RF1", "amount_minor", 300L,
                "kind", "REFUND", "source", Source.STORE_COLLECT, "refunded_at", AT_UTC)));

        assertThat(settlement().terminalRefunds("E1", "SO1")).singleElement().satisfies(r ->
                assertThat(r.refundedAt()).isEqualTo(LocalDateTime.ofInstant(AT, ZoneId.systemDefault())));
    }

    // ------------------------------------------------------------------ 夹具

    private void attach(Long paidAt) {
        assertThat(settlement().attachCollection(new PaidCollection("PO1", "S1", "SO1", "TWD", 1000, "ECPAY", null, null,
                paidAt))).isTrue();
        verify(payments).insertCollection(any(), any(), written.capture());
    }

    private LocalDateTime collectionRefundedAt() {
        verify(booked).recordCollectionRefund(any(), any(), anyLong(), written.capture(), any());
        return written.getValue();
    }

    private LocalDateTime orderRefundedAt() {
        var refund = ArgumentCaptor.forClass(StoreOrderSettlementService.OrderRefund.class);
        verify(booked).recordOrderRefund(refund.capture());
        return refund.getValue().refundedAt();
    }

    private static void assertNow(LocalDateTime value) {
        assertThat(value).isCloseTo(LocalDateTime.now(ZoneOffset.UTC), within(1, ChronoUnit.MINUTES));
    }

    private static AbnormalPayment abnormal(String source) {
        return new AbnormalPayment("E1", "S1", "SO1", "R1", "PO1", AbnormalReason.LATE, 1000L, 1000L, "TWD", "ECPAY",
                AT_UTC, null, null, null, 0, source, "MALL_ORDER", null);
    }

    private StoreOrderSettlementServiceImpl settlement() {
        var service = new StoreOrderSettlementServiceImpl(mock(TradeMappers.OrderMapper.class), orders, payments,
                mock(EventPublisher.class), only(PaidCollectionPort.class, null), only(InvoicePort.class, null), manager);
        service.setSequenceNumbers(new CountingNumbers());
        ReflectionTestUtils.setField(service, "refundPlans", mock(StoreOrderRefundMapper.class));
        return service;
    }

    private StoreOrderRefundServiceImpl refunds() {
        return new StoreOrderRefundServiceImpl(orders, payments, mock(StoreOrderRefundMapper.class),
                mock(TradeMappers.OrderItemMapper.class), mock(ai.neargo.shop.trade.order.mapper.RefundLedgerMapper.class),
                booked, only(ai.neargo.shop.trade.service.StoreTerminalRefundService.class, null),
                only(CollectionRefundPort.class, null), mock(ServiceLineRefunds.class), CashStepsFixture.taiwan(), manager,
                only(Clock.class, TAIPEI));
    }

    /** {@code bean} 为空 = 没有这个 Bean */
    private static <T> ObjectProvider<T> only(Class<T> type, T bean) {
        var beans = new StaticListableBeanFactory();
        if (bean != null) beans.addBean("it", bean);
        return beans.getBeanProvider(type);
    }
}
