package ai.neargo.shop.invoice.job;

import ai.neargo.shop.invoice.service.InvoiceSetupService;
import ai.neargo.shop.job.JobSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** IA10：号段巡检失败不能挡住同一任务里的空白号上报，失败仍要抛给 JobSupport 计数。 */
class InvoiceRangeWatermarkJobTest {

    private final InvoiceSetupService setup = mock(InvoiceSetupService.class);
    private final InvoiceRangeWatermarkJob job = new InvoiceRangeWatermarkJob(setup, mock(JobSupport.class));

    @Test
    @DisplayName("巡检失败时照样上报空白号，再把巡检的异常抛出")
    void blankReportStillRunsWhenWatchFails() {
        var failure = new IllegalStateException("号段巡检有 1 个单位失败");
        when(setup.watchRanges(any(Instant.class), any(Duration.class))).thenThrow(failure);
        when(setup.reportBlankRanges(any(Instant.class))).thenReturn(2);

        var thrown = assertThrows(IllegalStateException.class, () -> job.run(null));

        assertSame(failure, thrown);
        verify(setup).reportBlankRanges(any(Instant.class));
    }

    @Test
    @DisplayName("都成功时回告警、领号、空白上报的计数")
    void reportsCountsWhenAllSucceed() {
        when(setup.watchRanges(any(Instant.class), any(Duration.class))).thenReturn(new int[] {1, 2});
        when(setup.reportBlankRanges(any(Instant.class))).thenReturn(3);

        assertEquals("alerts=1 fetched=2 blank=3", job.run(null).detail());
    }
}
