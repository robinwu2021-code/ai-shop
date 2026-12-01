package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyAppointmentOperation;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Bounded lease-CAS scanner reads original terminals only; audit usernames never become an authenticated session. */
public final class AppointmentRecovery {
    private static final Logger LOG = LoggerFactory.getLogger(AppointmentRecovery.class);
    private final AppointmentPersistence db;
    private final AppointmentCoordinator coordinator;
    private final boolean revisionScan;

    public AppointmentRecovery(AppointmentPersistence db, AppointmentCoordinator coordinator, boolean revisionScan) {
        this.db = db;
        this.coordinator = coordinator;
        this.revisionScan = revisionScan;
    }
    public int scan() { return scanReport().completed(); }

    public RecoveryScanResult scanReport() {
        return revisionScan ? scanRevisions() : scanOperations();
    }

    private RecoveryScanResult scanRevisions() {
        var now = AppointmentPersistence.now();
        var claimedUntil = now.plusSeconds(30);
        var rows = db.tx(() -> {
            var due = db.arrangements.claimDue(now, 50);
            for (var revision : due) {
                AppointmentPersistence.require(moveRetry(revision, revision.getNextRetryAt(), claimedUntil) == 1);
            }
            return due;
        });
        int completed = 0;
        int pending = 0;
        int failed = 0;
        for (var row : rows) {
            try {
                coordinator.recover(db.operation(row.getChangeNo()));
                var latest = db.read(() -> db.arrangements.selectById(row.getId()));
                AppointmentPersistence.require(latest != null);
                if (BtyAppointmentArrangement.CONFIRMED.equals(latest.getStatus())
                        || BtyAppointmentArrangement.REJECTED.equals(latest.getStatus())
                        && !"RELEASE_REQUIRED".equals(latest.getRejectCode())) {
                    completed++;
                } else {
                    pending++;
                }
            } catch (RuntimeException error) {
                failed++;
                LOG.warn("Appointment recovery deferred operation={} failure={}", row.getChangeNo(),
                        error.getClass().getSimpleName());
                db.tx(() -> moveRetry(row, claimedUntil, now.plusSeconds(60)));
            }
        }
        return new RecoveryScanResult(rows.size(), completed, pending, failed);
    }

    private int moveRetry(BtyAppointmentArrangement row, LocalDateTime from, LocalDateTime to) {
        return db.arrangements.update(null, Wrappers.<BtyAppointmentArrangement>lambdaUpdate()
                .eq(BtyAppointmentArrangement::getTenantNo, row.getTenantNo())
                .eq(BtyAppointmentArrangement::getEntityNo, row.getEntityNo())
                .eq(BtyAppointmentArrangement::getStoreNo, row.getStoreNo())
                .eq(BtyAppointmentArrangement::getId, row.getId())
                .in(BtyAppointmentArrangement::getStatus, BtyAppointmentArrangement.APPLYING,
                        BtyAppointmentArrangement.RELEASING)
                .eq(BtyAppointmentArrangement::getNextRetryAt, from)
                .set(BtyAppointmentArrangement::getNextRetryAt, to));
    }

    private RecoveryScanResult scanOperations() {
        var now = AppointmentPersistence.now();
        // Rescheduled no-op rows move behind older due work even when every row is due at the next minute tick.
        // Filter live leases before LIMIT so unclaimable work cannot consume an entire batch.
        var rows = db.read(() -> db.operations.selectList(Wrappers.<BtyAppointmentOperation>lambdaQuery()
                .eq(BtyAppointmentOperation::getTenantNo, "MAIN").eq(BtyAppointmentOperation::getState, "PENDING")
                .le(BtyAppointmentOperation::getNextRetryAt, now)
                .and(q -> q.isNull(BtyAppointmentOperation::getLeaseUntil)
                        .or().lt(BtyAppointmentOperation::getLeaseUntil, now))
                .orderByAsc(BtyAppointmentOperation::getNextRetryAt, BtyAppointmentOperation::getId)
                .last("LIMIT 50")));
        int attempted = 0, completed = 0, pending = 0, failedCount = 0;
        for (var row : rows) {
            boolean claimed = db.tx(() -> db.operations.claim(row.getEntityNo(), row.getOperationNo(), row.getVersion(),
                    now, now.plusSeconds(30)) == 1);
            if (!claimed) { continue; }
            attempted++;
            boolean failed = false;
            try {
                var original = db.operation(row.getOperationNo());
                coordinator.recover(original);
                var current = db.operation(row.getOperationNo());
                if ("SUCCEEDED".equals(current.getState()) || "REJECTED".equals(current.getState())) {
                    completed++;
                } else {
                    pending++;
                    if ("RELEASE_REQUIRED".equals(current.getState())
                            || original.getReceipt() != null && current.getReceipt() == null) {
                        String nextAction = "RELEASE_REQUIRED".equals(current.getState())
                                ? "AUTHENTICATED_CANCEL" : "AUTHENTICATED_SAME_KEY_REPLAY";
                        LOG.info("beauty.appointment.recovery_handoff operationNo={} nextAction={}",
                                current.getOperationNo(), nextAction);
                    }
                }
            } catch (RuntimeException failure) {
                failed = true;
                failedCount++;
                // Do not log owner payloads or actor data. One corrupt original must not block later operations.
                LOG.warn("Appointment recovery deferred operation={} failure={}", row.getOperationNo(),
                        failure.getClass().getSimpleName());
            } finally {
                var nextAttempt = now.plusSeconds(failed ? 60 : 30);
                db.tx(() -> {
                    db.operations.update(null, Wrappers.<BtyAppointmentOperation>lambdaUpdate()
                            .eq(BtyAppointmentOperation::getId, row.getId())
                            .eq(BtyAppointmentOperation::getLeaseUntil, now.plusSeconds(30))
                            .set(BtyAppointmentOperation::getNextRetryAt, nextAttempt)
                            .set(BtyAppointmentOperation::getLeaseUntil, null));
                    return null;
                });
            }
        }
        return new RecoveryScanResult(attempted, completed, pending, failedCount);
    }
}
