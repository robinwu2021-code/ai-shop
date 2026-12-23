package ai.neargo.shop.beauty.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobResult;
import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.beauty.service.impl.AppointmentRecovery;
import ai.neargo.shop.beauty.service.impl.ReceptionRecovery;
import ai.neargo.shop.beauty.service.impl.RecoveryScanResult;
import ai.neargo.shop.beauty.service.impl.ServiceAftersaleServiceImpl;
import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout;
import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout.RecoveryRound;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 后台任务报出还没处理完的条数，告警规则认得每一个任务（TDD-美业准入兼容与监控 AC11、AC13）。 */
class BeautyJobBacklogTest {
    private final AppointmentRecovery appointments = mock(AppointmentRecovery.class);
    private final ReceptionRecovery receptions = mock(ReceptionRecovery.class);
    private final StoreSaleCheckout checkout = mock(StoreSaleCheckout.class);
    private final ServiceAftersaleServiceImpl aftersales = mock(ServiceAftersaleServiceImpl.class);

    @Test
    void recoveryJobsReportWhatIsStillPendingOrFailed() {
        when(appointments.scanReport()).thenReturn(new RecoveryScanResult(5, 5, 0, 0));
        when(receptions.scanReport()).thenReturn(new RecoveryScanResult(6, 2, 3, 1));
        assertThat(new AppointmentRecoveryJob(appointments).run(null).backlog()).isZero();
        JobResult reception = new ReceptionRecoveryJob(receptions).run(null);
        assertThat(reception.status()).isEqualTo(JobStatus.FAILED);
        assertThat(reception.backlog()).isEqualTo(4);
    }

    @Test
    void storeSaleRecoveryAddsRefundsThatDidNotMove() {
        when(checkout.recoverDue()).thenReturn(new RecoveryRound(10, 7, 0));
        when(aftersales.recoverDue()).thenReturn(new RecoveryRound(4, 2, 1));
        assertThat(new BeautyStoreSaleRecoveryJob(checkout, aftersales).run(null).backlog()).isEqualTo(5);
    }

    @Test
    void onlyTradeExceptionsAreABacklogAmongNotices() {
        assertThat(new BeautyNoticeJob(BeautyNoticeJob.TRADE_EXCEPTION, () -> 7).run(null).backlog()).isEqualTo(7);
        assertThat(new BeautyNoticeJob(BeautyNoticeJob.SERVICE_OVERDUE, () -> 7).run(null).backlog()).isNull();
    }

    @Test
    void alertRulesCoverEveryJob() throws Exception {
        String rules = Files.readString(Path.of(System.getProperty("user.dir")).toAbsolutePath().getParent()
                .getParent().getParent().resolve("deploy/alerts/beauty.json"));
        List<JobHandler> jobs = List.of(new AppointmentRecoveryJob(appointments), new ReceptionRecoveryJob(receptions),
                new BeautyStoreSaleRecoveryJob(checkout, aftersales),
                new BeautyNoticeJob(BeautyNoticeJob.APPOINTMENT_REMINDER, () -> 0),
                new BeautyNoticeJob(BeautyNoticeJob.SERVICE_OVERDUE, () -> 0),
                new BeautyNoticeJob(BeautyNoticeJob.TRADE_EXCEPTION, () -> 0));
        assertThat(jobs).allSatisfy(job -> assertThat(rules).contains('"' + job.name() + "\": {\"silentMin\""));
    }
}
