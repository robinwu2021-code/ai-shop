package ai.neargo.shop.beauty.job;

import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.beauty.service.impl.ReceptionRecovery;
import ai.neargo.shop.job.JobResults;

/** The existing worker scheduler drives bounded original-resource reconciliation without a staff session. */
public final class ReceptionRecoveryJob implements JobHandler {
    private final ReceptionRecovery recovery;
    public ReceptionRecoveryJob(ReceptionRecovery recovery) { this.recovery = recovery; }
    @Override public String name() { return "beauty-reception-recovery"; }
    @Override public JobResult run(JobInvocation invocation) {
        return JobResults.guarded("Reception recovery scan failed", () -> {
            var report = recovery.scanReport();
            String detail = "Reception recovery: " + report.detail();
            if (report.failed() > 0) { return JobResult.failed(detail, "RECEPTION_RECOVERY_FAILED").withBacklog(report.backlog()); }
            if (report.pending() > 0) { return JobResult.failed(detail, "RECEPTION_RECOVERY_PENDING").withBacklog(report.backlog()); }
            return JobResult.ok(detail).withBacklog(0);
        });
    }
}
