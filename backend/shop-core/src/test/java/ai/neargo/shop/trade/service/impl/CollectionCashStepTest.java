package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.settle.StoreTerminalPaymentPort;
import ai.neargo.shop.spi.settle.StoreTerminalRefundPort;
import ai.neargo.shop.store.entity.OrdTerminalPayment;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalRefundMapper;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.RefundLedgerMapper;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderRefundService.LineQty;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import ai.neargo.shop.trade.service.StoreTerminalRefundService;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.PlatformTransactionManager;

/** 收款与退款各处的金额要落在这个币种收得到的最小一笔上：台币到元，人民币到分（TDD-试算与报价统一 §3.1） */
class CollectionCashStepTest {

    private final OrdSubOrder order = new OrdSubOrder();
    private final TradeMappers.SubOrderMapper orders = mock(TradeMappers.SubOrderMapper.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);

    CollectionCashStepTest() {
        order.setId(1L);
        order.setStoreOrderNo("SO1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setAdmissionKind(StoreOrderServiceImpl.STORE_SALE);
        when(orders.selectOne(any())).thenReturn(order);
    }

    /** 三件共 100 元，按行退一件：台币退整元，零头留给后面的 */
    @ParameterizedTest
    @CsvSource({"TWD,3300,6600", "CNY,3333,6666"})
    void lineRefundsAreFlooredToTheStep(String currency, long one, long two) {
        order.setCurrency(currency);
        var rows = mock(OrderItemMapper.class);
        when(rows.selectList(any())).thenReturn(List.of(threeForAHundred()));
        var refunds = serviceLines(rows);

        assertThat(refunds.plan(order, List.of(new LineQty(7L, 1)), 10000).amountMinor()).isEqualTo(one);
        assertThat(refunds.plan(order, List.of(new LineQty(7L, 2)), 10000).amountMinor()).isEqualTo(two);
        assertThat(refunds.plan(order, List.of(new LineQty(7L, 3)), 10000).amountMinor()).as("全退").isEqualTo(10000);
    }

    /** 指定终端退款：先看落不落在步长上，再看够不够退 */
    @ParameterizedTest
    @CsvSource({"TWD,10050,BAD_REQUEST", "TWD,10100,PAY_REFUND_EXCEEDS", "CNY,10050,PAY_REFUND_EXCEEDS"})
    void aTerminalRefundMustBeOnTheStep(String currency, long amount, ErrorCode expected) {
        var paid = new OrdTerminalPayment();
        paid.setStoreOrderNo("SO1");
        paid.setAttemptNo("TPA1");
        paid.setCurrency(currency);
        paid.setStatus(CollectionAttemptStatus.SUCCEEDED);
        paid.setPaidMinor(10000L);
        var payments = mock(TerminalPaymentMapper.class);
        when(payments.selectOne(any())).thenReturn(paid);

        assertCode(expected, () -> terminalRefunds(payments).create(
                new StoreTerminalRefundService.Scope("E1", "S1", "U1", true), "SO1",
                new StoreTerminalRefundService.CreateCmd("K1", "PO1", amount, "AUTO", null, null)));
    }

    /** 指定终端收款：落在步长上的才往下走，这里往下走就撞上已有一笔在收 */
    @ParameterizedTest
    @CsvSource({"TWD,10050,BAD_REQUEST", "TWD,10000,STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS",
            "CNY,10050,STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS"})
    void aTerminalPaymentMustBeOnTheStep(String currency, long due, ErrorCode expected) {
        order.setCurrency(currency);
        order.setStatus(OrdSubOrder.WAIT_PAY);
        order.setPayAmount(due);
        var attempts = mock(TerminalPaymentMapper.class);
        when(attempts.selectCount(any())).thenReturn(1L);

        assertCode(expected, () -> terminalPayments(attempts).create(
                new StoreTerminalPaymentService.Scope("E1", "S1", "U1"), "SO1",
                new StoreTerminalPaymentService.CreateCmd("K1", "T1", null, currency)));
    }

    /** 整单按金额退：台币带零头的金额拒绝，人民币照退 */
    @Test
    void anOrderRefundMustBeOnTheStep() {
        order.setCurrency("TWD");
        assertCode(ErrorCode.BAD_REQUEST, () -> previewed(3350L));
        assertThat(previewed(3300L)).isEqualTo(3300);
        order.setCurrency("CNY");
        assertThat(previewed(3350L)).isEqualTo(3350);
    }

    /** 餐饮按菜退：整单已退的「退前、退后」各自取整再相减 */
    @ParameterizedTest
    @CsvSource({"TWD,3300", "CNY,3333"})
    void dishRefundsAreFlooredOnTheWholeOrder(String currency, long expected) {
        order.setCurrency(currency);
        order.setStatus(OrdSubOrder.COMPLETED);
        var plan = orderRefunds().previewLines(new StoreOrderRefundService.Scope("E1", "S1", "U1", true, true), "SO1",
                List.of(new LineQty(7L, 1)));
        assertThat(plan.refundableMinor()).isEqualTo(expected);
    }

    // ------------------------------------------------------------------ 夹具

    private long previewed(long amount) {
        order.setStatus(OrdSubOrder.COMPLETED);
        return orderRefunds().preview(new StoreOrderRefundService.Scope("E1", "S1", "U1", true, true), "SO1", amount,
                List.of()).legs().getFirst().amountMinor();
    }

    private static OrdItem threeForAHundred() {
        var item = new OrdItem();
        item.setId(7L);
        item.setQty(3);
        item.setPaidShareMinor(10000L);
        return item;
    }

    private static ServiceLineRefunds serviceLines(OrderItemMapper rows) {
        return new ServiceLineRefunds(rows, mock(StoreOrderRefundMapper.class), null, null, null, null,
                CashStepsFixture.taiwan());
    }

    private StoreTerminalRefundServiceImpl terminalRefunds(TerminalPaymentMapper payments) {
        var service = new StoreTerminalRefundServiceImpl(mock(TerminalRefundMapper.class), payments,
                mock(TradeMappers.OrderMapper.class), provider(StoreTerminalRefundPort.class), beans(Map.of())
                        .getBeanProvider(ai.neargo.shop.spi.merchant.ManagerGrantPort.class),
                beans(Map.of()).getBeanProvider(StoreTerminalPaymentService.class),
                CashStepsFixture.taiwan(), manager);
        service.setSubOrders(orders);
        return service;
    }

    private StoreTerminalPaymentServiceImpl terminalPayments(TerminalPaymentMapper attempts) {
        return new StoreTerminalPaymentServiceImpl(attempts, mock(TradeMappers.OrderMapper.class), orders,
                mock(OfflinePaymentMapper.class), mock(StoreOrderSettlementService.class),
                provider(StoreTerminalPaymentPort.class), CashStepsFixture.taiwan(), manager, Clock.systemUTC(), Duration.ofMinutes(10));
    }

    private StoreOrderRefundServiceImpl orderRefunds() {
        var payments = mock(OfflinePaymentMapper.class);
        when(payments.refundSources(anyString())).thenReturn(List.of(Map.of("record_no", "R1", "source", Source.OFFLINE,
                "method", "CASH", "amount_minor", 10000L, "refunded_minor", 0L, "terminal", 0)));
        var items = mock(TradeMappers.OrderItemMapper.class);
        when(items.selectList(any())).thenReturn(List.of(threeForAHundred()));
        return new StoreOrderRefundServiceImpl(orders, payments, mock(StoreOrderRefundMapper.class), items,
                mock(RefundLedgerMapper.class), mock(StoreOrderSettlementService.class),
                beans(Map.of()).getBeanProvider(StoreTerminalRefundService.class),
                beans(Map.of()).getBeanProvider(ai.neargo.shop.spi.pay.CollectionRefundPort.class),
                mock(ServiceLineRefunds.class), CashStepsFixture.taiwan(), manager, beans(Map.of()).getBeanProvider(Clock.class));
    }

    private static <T> org.springframework.beans.factory.ObjectProvider<T> provider(Class<T> type) {
        return beans(Map.of("it", mock(type))).getBeanProvider(type);
    }

    private static StaticListableBeanFactory beans(Map<String, ?> beans) {
        var factory = new StaticListableBeanFactory();
        beans.forEach(factory::addBean);
        return factory;
    }

    private static void assertCode(ErrorCode expected, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThat(catchThrowableOfType(BizException.class, call).errorCode()).isEqualTo(expected);
    }
}
