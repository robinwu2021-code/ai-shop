package ai.neargo.shop.beauty.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Frozen work-order facts expose no execution or payment permission.
 *
 * <p>{@code revision} is the work-order row revision that service submission compares as
 * {@code expectedRevision}. Only the work-order read ({@code GET work-order}) fills the current
 * value; frozen open/walk-in results replay it as 0 and must not be used for a submission.
 */
public record WorkOrderVO(String workOrderNo, String appointmentNo, long scopeRevision, String status,
        String submissionNo,
        String sourceState, String operationNo, String operationState, List<String> taskNos,
        OffsetDateTime plannedStartAt, long revision) {
    public WorkOrderVO { taskNos = List.copyOf(taskNos); }

    /** Pre-revision shape for frozen results and existing callers; the revision reads as 0. */
    public WorkOrderVO(String workOrderNo, String appointmentNo, long scopeRevision, String status,
            String submissionNo, String sourceState, String operationNo, String operationState, List<String> taskNos,
            OffsetDateTime plannedStartAt) {
        this(workOrderNo, appointmentNo, scopeRevision, status, submissionNo, sourceState, operationNo,
                operationState, taskNos, plannedStartAt, 0L);
    }
}
