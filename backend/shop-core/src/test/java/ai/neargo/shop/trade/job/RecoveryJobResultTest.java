package ai.neargo.shop.trade.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.job.JobSupport;
import ai.neargo.shop.promotion.job.FissionRewardGrantJob;
import ai.neargo.shop.promotion.service.FissionRewardService;
import ai.neargo.shop.trade.service.AfterSaleRuleService;
import ai.neargo.shop.trade.service.AfterSaleRuleService.AfterSaleRuleVO;
import ai.neargo.shop.trade.service.AfterSaleService;
import ai.neargo.shop.trade.service.IndustryTransactionRecoveryService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 逐笔任务的结果：有没处理成的报失败并写明几笔，还在等的不算。 */
class RecoveryJobResultTest {

    private final JobSupport jobs = mock(JobSupport.class);
    private final AfterSaleService afterSales = mock(AfterSaleService.class);
    private final AfterSaleRuleService rules = mock(AfterSaleRuleService.class);
    private final AfterSaleTimeoutJob timeout = new AfterSaleTimeoutJob(afterSales, rules, jobs);

    @BeforeEach
    void rule() {
        when(rules.get()).thenReturn(new AfterSaleRuleVO(true, 1L, 24, List.of(), 48, 7, 48, 3, null, null));
    }

    @Test
    void afterSaleTimeoutCountsFailuresOfAllThreeKindsAndHandlesTheRest() {
        when(afterSales.idlePendingNos(anyLong(), anyInt())).thenReturn(List.of("A1", "A2"));
        when(afterSales.unshippedReturnNos(anyLong(), anyInt())).thenReturn(List.of("B1", "B2"));
        when(afterSales.unconfirmedReturnNos(anyLong(), anyInt())).thenReturn(List.of("C1"));
        doThrow(new IllegalStateException("down")).when(afterSales).remindOverdue("A1");
        doThrow(new IllegalStateException("down")).when(afterSales).autoCloseUnshipped("B1");

        var result = timeout.run(null);

        verify(afterSales).remindOverdue("A2");
        verify(afterSales).autoCloseUnshipped("B2");
        verify(afterSales).remindUnconfirmedReturn("C1");
        assertThat(result.status()).isEqualTo(JobStatus.FAILED);
        assertThat(result.detail()).isEqualTo("超时提醒 1 笔、关闭 1 笔、退货待确认提醒 1 笔，2 笔没处理成，下一轮再试");
    }

    @Test
    void afterSaleTimeoutWithNothingDueStaysQuiet() {
        var result = timeout.run(null);
        assertThat(result.status()).isEqualTo(JobStatus.SUCCESS);
        assertThat(result.detail()).isNull();
    }

    @Test
    void industryRecoveryFailsOnlyForRowsThatErrored() {
        var service = mock(IndustryTransactionRecoveryService.class);
        var job = new IndustryTransactionRecoveryJob(service, jobs);
        when(service.recoverDue(anyLong(), anyInt()))
                .thenReturn(new IndustryTransactionRecoveryService.Batch(5, 2, 3, 0))
                .thenReturn(new IndustryTransactionRecoveryService.Batch(5, 2, 2, 1));

        assertThat(job.run(null).status()).as("付款还没结果的接着等").isEqualTo(JobStatus.SUCCESS);
        var failed = job.run(null);
        assertThat(failed.status()).isEqualTo(JobStatus.FAILED);
        assertThat(failed.detail()).isEqualTo("claimed=5, complete=2, pending=2, failed=1");
    }

    @Test
    void fissionRewardFailsWhenSomeCouldNotBeGranted() {
        var service = mock(FissionRewardService.class);
        var job = new FissionRewardGrantJob(service);
        when(service.grantDue(anyInt())).thenReturn(new FissionRewardService.Result(2, 1))
                .thenReturn(new FissionRewardService.Result(2, 0)).thenReturn(new FissionRewardService.Result(0, 0));

        var failed = job.run(null);
        assertThat(failed.status()).isEqualTo(JobStatus.FAILED);
        assertThat(failed.detail()).isEqualTo("发出 2 条邀请的奖励，1 条没发成、过后重试");
        assertThat(job.run(null).status()).isEqualTo(JobStatus.SUCCESS);
        assertThat(job.run(null).detail()).isNull();
    }
}
