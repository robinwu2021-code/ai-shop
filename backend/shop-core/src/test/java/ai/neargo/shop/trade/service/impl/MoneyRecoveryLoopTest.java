package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.CollectionStatusPort;
import ai.neargo.shop.spi.settle.StoreTerminalPaymentPort;
import ai.neargo.shop.spi.settle.StoreTerminalRefundPort;
import ai.neargo.shop.store.entity.OrdTerminalPayment;
import ai.neargo.shop.store.entity.OrdTerminalRefund;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalRefundMapper;
import ai.neargo.shop.trade.order.entity.OrdRefundExecution;
import ai.neargo.shop.trade.order.refund.service.RefundExecutionStore;
import ai.neargo.shop.trade.order.refund.service.impl.BasicRefundExecutionServiceImpl;
import ai.neargo.shop.trade.service.CollectionEntry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

/** 资金类恢复的逐条循环：一条失败其余照做、按原顺序、返回数只含做成的。渠道回查结果的细节由 {@code StoreOrderMysqlTest} 盯。 */
class MoneyRecoveryLoopTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-20T04:00:00Z"), ZoneOffset.UTC);
    private static final LocalDateTime NOW = LocalDateTime.now(CLOCK);

    // ---- 线上退款 ----

    private final RefundExecutionStore store = mock(RefundExecutionStore.class);
    private final BasicRefundExecutionServiceImpl refundExecutions = new BasicRefundExecutionServiceImpl(null, store, null,
            null, null, null, null, null, null);

    @Test
    void refundExecutionsKeepGoingAfterOneFails() {
        var rows = List.of(execution("R1"), execution("R2"), execution("R3"));
        when(store.due(7L, 3)).thenReturn(rows);
        when(store.currentSource("R2")).thenThrow(new IllegalStateException("near-pay 不可达"));

        assertThat(refundExecutions.recoverDue(7L, 3)).isEqualTo(2);

        var order = inOrder(store);
        order.verify(store).currentSource("R1");
        order.verify(store).currentSource("R2");
        order.verify(store).currentSource("R3");
    }

    @Test
    void refundExecutionsMayAllFailOrBeEmpty() {
        var rows = List.of(execution("R1"), execution("R2"));
        when(store.due(anyLong(), anyInt())).thenReturn(rows).thenReturn(List.of());
        when(store.currentSource(any())).thenThrow(new IllegalStateException("near-pay 不可达"));

        assertThat(refundExecutions.recoverDue(7L, 2)).isZero();
        verify(store, times(2)).currentSource(any());
        assertThat(refundExecutions.recoverDue(7L, 2)).isZero();
    }

    @Test
    void anErrorStopsTheRound() {
        var rows = List.of(execution("R1"), execution("R2"));
        when(store.due(anyLong(), anyInt())).thenReturn(rows);
        when(store.currentSource("R1")).thenThrow(new OutOfMemoryError("进程要停了"));

        assertThatThrownBy(() -> refundExecutions.recoverDue(7L, 2)).isInstanceOf(OutOfMemoryError.class);
        verify(store, times(0)).currentSource("R2");
    }

    private static OrdRefundExecution execution(String no) {
        var row = mock(OrdRefundExecution.class);
        when(row.getExecutionNo()).thenReturn(no);
        return row;
    }

    // ---- 收款码 / 付款链接 ----

    @Test
    void collectionAttemptsKeepGoingAfterOneFails() {
        var attempts = mock(TerminalPaymentMapper.class);
        var due = List.of(payment("A1", "P1"), payment("A2", "P2"), payment("A3", "P3"));
        when(attempts.selectList(any())).thenReturn(due);
        when(attempts.update(any(), any())).thenReturn(1);
        var port = mock(CollectionStatusPort.class);
        when(port.status(any(), any(), eq("P1"))).thenThrow(new IllegalStateException("near-pay 不可达"));
        when(port.status(any(), any(), eq("P2"))).thenReturn(Optional.empty());
        when(port.status(any(), any(), eq("P3")))
                .thenReturn(Optional.of(new CollectionStatusPort.Status(CollectionStatusPort.VOIDED, null)));

        var service = new CollectionAttemptsImpl(attempts, null, null, provider(port),
                mock(PlatformTransactionManager.class), CLOCK);
        assertThat(service.reconcile(3)).as("查不到结果的与失败的都不算收尾").isEqualTo(1);
        verify(port, times(3)).status(any(), any(), any());
    }

    // ---- 终端收款 ----

    @Test
    void terminalPaymentsKeepGoingAfterOneFails() {
        var attempts = mock(TerminalPaymentMapper.class);
        OrdTerminalPayment a1 = payment("A1", "P1"), a2 = payment("A2", "P2"), a3 = payment("A3", "P3");
        when(attempts.selectList(any())).thenReturn(List.of(a1, a2, a3));
        when(attempts.selectOne(any())).thenReturn(a1, a2, a3);
        when(attempts.update(any(), any())).thenReturn(1);
        var port = mock(StoreTerminalPaymentPort.class);
        when(port.query(any(), any(), eq("P1"), any(), anyBoolean())).thenThrow(new IllegalStateException("near-pay 不可达"));
        when(port.query(any(), any(), eq("P2"), any(), anyBoolean())).thenReturn(Optional.empty());
        when(port.query(any(), any(), eq("P3"), any(), anyBoolean())).thenReturn(Optional.of(closed("P3")));

        var service = new StoreTerminalPaymentServiceImpl(attempts, null, null, null, null, provider(port), null,
                mock(PlatformTransactionManager.class), CLOCK, Duration.ofMinutes(10));
        assertThat(service.reconcile(3)).as("仍待刷卡的与失败的都不算收尾").isEqualTo(1);
        verify(port, times(3)).query(any(), any(), any(), any(), eq(true));
    }

    private static StoreTerminalPaymentPort.Payment closed(String payOrderNo) {
        return new StoreTerminalPaymentPort.Payment(payOrderNo, null, null, null, "CLOSED", 0, 0, null, null, null,
                null, null, null, null, null, null);
    }

    private static OrdTerminalPayment payment(String no, String payOrderNo) {
        var row = new OrdTerminalPayment();
        row.setAttemptNo(no);
        row.setPayOrderNo(payOrderNo);
        row.setEntry(CollectionEntry.TERMINAL_READER);
        row.setStatus("PENDING");
        row.setCreatedAt(NOW.minusMinutes(5));
        return row;
    }

    // ---- 终端退款 ----

    @Test
    void terminalRefundsCountRejectionsButNotFailuresOrUntouchedRows() {
        var refunds = mock(TerminalRefundMapper.class);
        var due = List.of(refund("T1", NOW.minusMinutes(5)), refund("T2", NOW.minusMinutes(5)),
                refund("T3", NOW.plusMinutes(5)), refund("T4", NOW.minusMinutes(5)));
        when(refunds.selectList(any())).thenReturn(due);
        when(refunds.selectOne(any())).thenReturn(due.getLast());
        when(refunds.update(any(), any())).thenReturn(1);
        var port = mock(StoreTerminalRefundPort.class);
        when(port.query(any(), any(), eq("T1"))).thenThrow(new IllegalStateException("near-pay 不可达"));
        doThrow(BizException.of(ErrorCode.CONFLICT)).when(port).query(any(), any(), eq("T2"));
        when(port.query(any(), any(), eq("T4"))).thenReturn(Optional.empty());

        var service = new StoreTerminalRefundServiceImpl(refunds, null, null, provider(port), null, null, null,
                mock(PlatformTransactionManager.class), CLOCK);
        assertThat(service.reconcile(4)).as("明确被拒的与过期释放的算，失败的与没到时限的不算").isEqualTo(2);
        verify(port, times(3)).query(any(), any(), any());
    }

    private static OrdTerminalRefund refund(String no, LocalDateTime expireAt) {
        var row = new OrdTerminalRefund();
        row.setRefundAttemptNo(no);
        row.setStatus("PREPARED");
        row.setCreatedAt(NOW.minusMinutes(10));
        row.setExpireAt(expireAt);
        return row;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }
}
