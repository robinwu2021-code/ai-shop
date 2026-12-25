package ai.neargo.shop.food.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.DiningOrderBatchVO;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.service.DiningOrderService;
import ai.neargo.shop.food.service.support.OrderRecoveryLease;
import ai.neargo.shop.observability.MdcTasks;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/** 「再查一次」：谁去问、等多久、问完租约怎么收（TDD-餐饮结转查询与再查 §1.3）。 */
class CarryRecheckTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 25, 4, 0);
    private static final LocalDateTime LEASE = NOW.plusMinutes(2);

    private final OrderBatchMapper batches = mock(OrderBatchMapper.class);
    private final OrderRecoveryLease lease = mock(OrderRecoveryLease.class);
    private final DiningOrderService orders = mock(DiningOrderService.class);
    private final CarryRecheck recheck = new CarryRecheck(batches, lease, () -> orders,
            Clock.fixed(Instant.parse("2026-12-25T04:00:00Z"), ZoneOffset.UTC), Duration.ofMillis(300));

    private void batch(String status, LocalDateTime due) {
        var row = new FnbOrderBatch();
        row.setId(7L);
        row.setStatus(status);
        row.setNextRecoveryAt(due);
        when(batches.selectOne(any())).thenReturn(row);
        // 十秒内刚有人开始查的抢不到，别的都抢得到
        when(lease.claim(eq(7L), eq("E"), eq("S"), eq(due), any(), eq(LEASE.minusSeconds(10)), eq(LEASE)))
                .thenReturn(due == null || !due.isAfter(LEASE.minusSeconds(10)));
    }

    private void answers(String status) {
        var result = mock(DiningOrderBatchVO.class);
        when(result.status()).thenReturn(status);
        when(orders.recoverOriginal("E", "S", "B1")).thenReturn(result);
    }

    private void finished() {
        verify(lease, timeout(1000)).finish(7L, "E", "S", LEASE, DiningTransactionRecoveryServiceImpl.FINISHED);
    }

    private void leaseIsKept() {
        verify(lease, never()).finish(anyLong(), anyString(), anyString(), any(), any());
    }

    @Test
    void aSettledAnswerEndsTheRecovery() {
        batch("UNKNOWN", null);
        answers("ACCEPTED");
        assertThat(recheck.check("E", "S", "B1")).isTrue();
        finished();
    }

    /** 后台那次查询的日志，也要找得到是哪次按的 */
    @Test
    void theLookupKeepsTheRequestId() {
        batch("UNKNOWN", null);
        var seen = new AtomicReference<String>();
        when(orders.recoverOriginal("E", "S", "B1")).thenAnswer(call -> {
            seen.set(MDC.get(MdcTasks.REQUEST_ID));
            throw new IllegalStateException("零售不通");
        });
        try (var request = MdcTasks.requestScope("R-1")) {
            recheck.check("E", "S", "B1");
        }
        assertThat(seen.get()).isEqualTo("R-1");
    }

    /** 还是查不到：租约留着，恢复任务两分钟后接着查 */
    @Test
    void anAnswerThatIsStillUnknownLeavesItToTheRecoveryTask() {
        batch("UNKNOWN", NOW.minusMinutes(1));
        answers("UNKNOWN");
        assertThat(recheck.check("E", "S", "B1")).isTrue();
        leaseIsKept();
    }

    @Test
    void retailNeverHavingTheOrderCountsAsAnAnswer() {
        batch("UNKNOWN", null);
        when(orders.recoverOriginal("E", "S", "B1")).thenThrow(BizException.of(ErrorCode.NOT_FOUND));
        when(orders.settleRejected("E", "S", "B1")).thenReturn(true);
        assertThat(recheck.check("E", "S", "B1")).isTrue();
        finished();
    }

    @Test
    void retailDownIsNotAnAnswer() {
        batch("UNKNOWN", null);
        when(orders.recoverOriginal("E", "S", "B1")).thenThrow(new IllegalStateException("零售不通"));
        assertThat(recheck.check("E", "S", "B1")).isFalse();
        leaseIsKept();
    }

    /** 等不到就先回，那次查询做完照样落定 */
    @Test
    void aSlowAnswerIsNotWaitedForButStillCounts() throws Exception {
        batch("UNKNOWN", null);
        var release = new CountDownLatch(1);
        var result = mock(DiningOrderBatchVO.class);
        when(result.status()).thenReturn("ACCEPTED");
        when(orders.recoverOriginal("E", "S", "B1")).thenAnswer(call -> {
            release.await();
            return result;
        });
        assertThat(recheck.check("E", "S", "B1")).isFalse();
        leaseIsKept();
        release.countDown();
        finished();
    }

    /** 两台手机同时按，只有一个去问；恢复任务一分钟前查过、租约没到期的，还是可以再问 */
    @Test
    void onlyAFreshLookupKeepsOthersOut() {
        batch("UNKNOWN", LEASE.minusSeconds(3));
        assertThat(recheck.check("E", "S", "B1")).isFalse();
        verifyNoInteractions(orders);

        batch("UNKNOWN", LEASE.minusMinutes(1));
        answers("UNKNOWN");
        assertThat(recheck.check("E", "S", "B1")).isTrue();
        verify(orders).recoverOriginal("E", "S", "B1");
    }

    /** 已经有结果、或等客人付款的，不用问送单结果 */
    @Test
    void anOrderWithAResultIsNotAskedAgain() {
        batch("BOUND", null);
        assertThat(recheck.check("E", "S", "B1")).isTrue();
        verifyNoInteractions(orders, lease);
    }
}
