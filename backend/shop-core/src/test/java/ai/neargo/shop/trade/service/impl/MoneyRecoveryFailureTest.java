package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.promotion.entity.EntUseIntent;
import ai.neargo.shop.promotion.entity.PmtPlatformSubsidy;
import ai.neargo.shop.promotion.mapper.EntUseIntentMapper;
import ai.neargo.shop.promotion.mapper.PmtPlatformSubsidyMapper;
import ai.neargo.shop.promotion.service.impl.CouponUseServiceImpl;
import ai.neargo.shop.promotion.service.impl.PlatformSubsidyServiceImpl;
import ai.neargo.shop.spi.pay.CollectionStatusPort;
import ai.neargo.shop.spi.settle.PlatformSubsidySettlementPort;
import ai.neargo.shop.spi.settle.PlatformSubsidySettlementPort.SubsidyEntry;
import ai.neargo.shop.spi.settle.StoreTerminalPaymentPort;
import ai.neargo.shop.spi.settle.StoreTerminalRefundPort;
import ai.neargo.shop.spi.marketing.ActivityOrderFactsPort;
import ai.neargo.shop.spi.trade.StoredValueTenderPort;
import ai.neargo.shop.store.entity.OrdTerminalPayment;
import ai.neargo.shop.store.entity.OrdTerminalRefund;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalRefundMapper;
import ai.neargo.shop.storedvalue.entity.SvUseIntent;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.UseIntentMapper;
import ai.neargo.shop.storedvalue.service.impl.StoredValuePaymentServiceImpl;
import ai.neargo.shop.trade.order.entity.OrdRefundExecution;
import ai.neargo.shop.trade.order.refund.service.RefundExecutionStore;
import ai.neargo.shop.trade.order.refund.service.impl.BasicRefundExecutionServiceImpl;
import ai.neargo.shop.trade.service.CollectionEntry;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.stubbing.Answer;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 资金类恢复在失败时的行为，三条一批：谁失败都不影响别的、返回数、日志级别与内容、推后重试的次数；{@link Error} 往外抛、本批停下。
 */
class MoneyRecoveryFailureTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-20T04:00:00Z"), ZoneOffset.UTC);
    private static final LocalDateTime NOW = LocalDateTime.now(CLOCK);
    private static final List<String> NOS = List.of("N1", "N2", "N3");

    /** 一批的计数；循环不回失败数的为 -1 */
    private record Counts(int done, int failed) { }

    /** 逐条碰到的单号，与在哪一条抛什么 */
    private static final class Calls {
        final List<String> seen = new ArrayList<>();
        String failing;
        Throwable failure;

        void on(String no) throws Throwable {
            seen.add(no);
            if (no.equals(failing)) throw failure;
        }

        <T> Answer<T> then(int argument, Function<String, T> result) {
            return call -> {
                String no = call.getArgument(argument);
                on(no);
                return result.apply(no);
            };
        }
    }

    private interface Round {
        Counts run();
    }

    /** {@code deferrals}：到目前为止把行推后重试的次数，没有这一步的恒为 0 */
    private record Prepared(Round round, java.util.function.IntSupplier deferrals) { }

    private record Loop(String name, Class<?> logger, boolean countsFailures, boolean defers, String warning,
                        boolean logsStack, Function<Calls, Prepared> prepare) {
        @Override public String toString() {
            return name;
        }
    }

    @BeforeAll
    static void tableInfo() {
        for (Class<?> type : List.of(SvUseIntent.class, EntUseIntent.class, PmtPlatformSubsidy.class)) {
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), type);
        }
    }

    static Stream<Loop> loops() {
        String cause = "java.lang.IllegalStateException: 不可达";
        return Stream.of(
                new Loop("线上退款", BasicRefundExecutionServiceImpl.class, false, false,
                        "refund recovery %s retained: IllegalStateException", false, MoneyRecoveryFailureTest::refundExecutions),
                new Loop("收款码与付款链接", CollectionAttemptsImpl.class, true, false,
                        "[collection-attempt] 对账回查失败 attempt=%s cause=" + cause, false, MoneyRecoveryFailureTest::collections),
                new Loop("终端收款", StoreTerminalPaymentServiceImpl.class, true, false,
                        "[terminal-payment] 补偿回查失败 attempt=%s cause=" + cause, false,
                        MoneyRecoveryFailureTest::terminalPayments),
                new Loop("终端退款", StoreTerminalRefundServiceImpl.class, true, false,
                        "[terminal-refund] 补偿失败 attempt=%s cause=" + cause, false, MoneyRecoveryFailureTest::terminalRefunds),
                new Loop("平台补贴", PlatformSubsidyServiceImpl.class, true, false,
                        "[平台补贴] 没送成，下一轮重试 %s", true, MoneyRecoveryFailureTest::subsidies),
                new Loop("储值付款", StoredValuePaymentServiceImpl.class, true, true,
                        "[stored-value] 付款 %s 还没做完", true, MoneyRecoveryFailureTest::storedValue),
                new Loop("券占用", CouponUseServiceImpl.class, false, true,
                        "[券] 占用恢复失败，5 分钟后再试 operation=%s", true, MoneyRecoveryFailureTest::coupons));
    }

    @ParameterizedTest
    @MethodSource("loops")
    void theFirstFailureLeavesTheRestAlone(Loop loop) {
        oneFailure(loop, "N1");
    }

    @ParameterizedTest
    @MethodSource("loops")
    void theLastFailureKeepsWhatWasDone(Loop loop) {
        oneFailure(loop, "N3");
    }

    private static void oneFailure(Loop loop, String failing) {
        var calls = new Calls();
        var prepared = loop.prepare().apply(calls);
        calls.failing = failing;
        calls.failure = new IllegalStateException("不可达");

        var log = new ListAppender<ILoggingEvent>();
        var logger = (Logger) LoggerFactory.getLogger(loop.logger());
        log.start();
        logger.addAppender(log);
        Counts counts;
        try {
            counts = prepared.round().run();
        } finally {
            logger.detachAppender(log);
        }

        assertThat(calls.seen).containsExactlyElementsOf(NOS);
        assertThat(counts).isEqualTo(new Counts(2, loop.countsFailures() ? 1 : -1));
        assertThat(prepared.deferrals().getAsInt()).isEqualTo(loop.defers() ? 1 : 0);
        var warnings = log.list.stream().filter(e -> e.getLevel().isGreaterOrEqual(Level.WARN)).toList();
        assertThat(warnings).singleElement().satisfies(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.WARN);
            assertThat(e.getFormattedMessage()).isEqualTo(loop.warning().formatted(failing));
            assertThat(e.getThrowableProxy() != null).isEqualTo(loop.logsStack());
        });
    }

    @ParameterizedTest
    @MethodSource("loops")
    void anErrorGoesOutAndStopsTheRound(Loop loop) {
        var calls = new Calls();
        var prepared = loop.prepare().apply(calls);
        calls.failing = "N2";
        calls.failure = new NoClassDefFoundError("进程要停了");

        assertThatThrownBy(() -> prepared.round().run()).isSameAs(calls.failure);
        assertThat(calls.seen).containsExactly("N1", "N2");
        assertThat(prepared.deferrals().getAsInt()).as("Error 不推后重试").isZero();
    }

    // ---- 各循环 ----

    private static Prepared refundExecutions(Calls calls) {
        var store = mock(RefundExecutionStore.class);
        var rows = NOS.stream().map(no -> {
            var row = mock(OrdRefundExecution.class);
            when(row.getExecutionNo()).thenReturn(no);
            return row;
        }).toList();
        when(store.due(anyLong(), anyInt())).thenReturn(rows);
        when(store.currentSource(any())).thenAnswer(calls.then(0, no -> null));
        var service = new BasicRefundExecutionServiceImpl(null, store, null, null, null, null, null, null, null);
        return new Prepared(() -> new Counts(service.recoverDue(7L, 3), -1), () -> 0);
    }

    private static Prepared collections(Calls calls) {
        var attempts = mock(TerminalPaymentMapper.class);
        var rows = NOS.stream().map(MoneyRecoveryFailureTest::payment).toList();
        when(attempts.selectList(any())).thenReturn(rows);
        when(attempts.update(any(), any())).thenReturn(1);
        var port = mock(CollectionStatusPort.class);
        when(port.status(any(), any(), any())).thenAnswer(calls.then(2,
                no -> Optional.of(new CollectionStatusPort.Status(CollectionStatusPort.VOIDED, null))));
        var service = new CollectionAttemptsImpl(attempts, null, null, provider(port),
                mock(PlatformTransactionManager.class), CLOCK);
        return new Prepared(() -> counts(service.reconcile(3)), () -> 0);
    }

    private static Prepared terminalPayments(Calls calls) {
        var attempts = mock(TerminalPaymentMapper.class);
        var rows = NOS.stream().map(MoneyRecoveryFailureTest::payment).toList();
        when(attempts.selectList(any())).thenReturn(rows);
        when(attempts.selectOne(any())).thenAnswer(byNo(rows, OrdTerminalPayment::getAttemptNo));
        when(attempts.update(any(), any())).thenReturn(1);
        var port = mock(StoreTerminalPaymentPort.class);
        when(port.query(any(), any(), any(), any(), anyBoolean())).thenAnswer(calls.then(2,
                no -> Optional.of(new StoreTerminalPaymentPort.Payment(no, null, null, null, "CLOSED", 0, 0, null, null,
                        null, null, null, null, null, null, null))));
        var service = new StoreTerminalPaymentServiceImpl(attempts, null, null, null, null, provider(port), null,
                mock(PlatformTransactionManager.class), CLOCK, Duration.ofMinutes(10));
        return new Prepared(() -> counts(service.reconcile(3)), () -> 0);
    }

    private static Prepared terminalRefunds(Calls calls) {
        var refunds = mock(TerminalRefundMapper.class);
        var rows = NOS.stream().map(no -> {
            var row = new OrdTerminalRefund();
            row.setRefundAttemptNo(no);
            row.setStatus("PREPARED");
            row.setCreatedAt(NOW.minusMinutes(10));
            row.setExpireAt(NOW.minusMinutes(5));
            return row;
        }).toList();
        when(refunds.selectList(any())).thenReturn(rows);
        when(refunds.selectOne(any())).thenAnswer(byNo(rows, OrdTerminalRefund::getRefundAttemptNo));
        when(refunds.update(any(), any())).thenReturn(1);
        var port = mock(StoreTerminalRefundPort.class);
        when(port.query(any(), any(), any())).thenAnswer(calls.then(2, no -> Optional.empty()));
        var service = new StoreTerminalRefundServiceImpl(refunds, null, null, provider(port), null, null, null,
                mock(PlatformTransactionManager.class), CLOCK);
        return new Prepared(() -> counts(service.reconcile(3)), () -> 0);
    }

    private static Prepared subsidies(Calls calls) {
        var mapper = mock(PmtPlatformSubsidyMapper.class);
        var rows = NOS.stream().map(no -> {
            var row = new PmtPlatformSubsidy();
            row.setEntryNo(no);
            row.setStoreOrderNo("SO-" + no);
            row.setSubsidyAmount(100L);
            row.setOccurredAt(NOW);
            return row;
        }).toList();
        when(mapper.selectList(any())).thenReturn(rows);
        var settlement = mock(PlatformSubsidySettlementPort.class);
        doAnswer(call -> {
            calls.on(call.<SubsidyEntry>getArgument(0).entryNo());
            return null;
        }).when(settlement).submit(any());
        var service = new PlatformSubsidyServiceImpl(mapper, null, null, settlement);
        return new Prepared(() -> {
            var out = service.dispatch(3);
            return new Counts(out.sent(), out.failed());
        }, () -> 0);
    }

    private static Prepared storedValue(Calls calls) {
        var intents = mock(UseIntentMapper.class);
        var rows = NOS.stream().map(no -> {
            var row = new SvUseIntent();
            row.setOperationNo(no);
            row.setStatus(SvUseIntent.HELD);
            return row;
        }).toList();
        when(intents.selectList(any())).thenReturn(rows);
        when(intents.selectOne(any())).thenAnswer(byNo(rows, SvUseIntent::getOperationNo));
        var tender = mock(StoredValueTenderPort.class);
        // 订单收下的同时别处已经扣完：本条到此为止，不进扣款明细
        when(tender.accept(any())).thenAnswer(calls.then(0, no -> {
            rows.get(NOS.indexOf(no)).setStatus(SvUseIntent.COMMITTED);
            return true;
        }));
        var service = new StoredValuePaymentServiceImpl(intents, null, null, null, null, null, null, tender, null, null,
                null, null, mock(PlatformTransactionManager.class));
        return new Prepared(() -> {
            var out = service.recover(3);
            return new Counts(out.done(), out.failed());
        }, () -> updates(intents));
    }

    private static Prepared coupons(Calls calls) {
        var intents = mock(EntUseIntentMapper.class);
        var rows = NOS.stream().map(no -> {
            var row = new EntUseIntent();
            row.setOperationNo(no);
            row.setSourceNo(no);
            return row;
        }).toList();
        when(intents.selectList(any())).thenReturn(rows);
        var orders = mock(ActivityOrderFactsPort.class);
        when(orders.placed(any(), any())).thenAnswer(calls.then(1, no -> true));
        var service = new CouponUseServiceImpl(null, intents, null, null, orders, null, null, null, null, null,
                mock(PlatformTransactionManager.class));
        return new Prepared(() -> new Counts(service.recoverPending(3), -1), () -> updates(intents));
    }

    private static Counts counts(RecoveryBatch.Tally round) {
        return new Counts(round.done(), round.failed());
    }

    private static int updates(Object mapper) {
        return (int) mockingDetails(mapper).getInvocations().stream()
                .filter(call -> "update".equals(call.getMethod().getName())).count();
    }

    private static OrdTerminalPayment payment(String no) {
        var row = new OrdTerminalPayment();
        row.setAttemptNo(no);
        row.setPayOrderNo(no);
        row.setEntry(CollectionEntry.TERMINAL_READER);
        row.setStatus("PENDING");
        row.setCreatedAt(NOW.minusMinutes(5));
        return row;
    }

    /** 按查询条件里带的单号回对应的行 */
    private static <T> Answer<T> byNo(List<T> rows, Function<T, String> no) {
        return call -> {
            AbstractWrapper<?, ?, ?> query = call.getArgument(0);
            query.getSqlSegment();
            return rows.stream().filter(row -> query.getParamNameValuePairs().containsValue(no.apply(row)))
                    .findFirst().orElseThrow();
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }
}
