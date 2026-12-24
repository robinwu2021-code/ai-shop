package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Frozen work-order facts expose no execution or payment permission.
 *
 * <p>{@code taskRevision} is the task row revision that service submission
 * ({@code tasks[].expectedRevision}) and task preparation ({@code expectedTaskRevision}) compare;
 * it is not {@code scopeRevision} (the work-order scope the task was frozen under).
 *
 * @param aftersaleNo 给哪条售后免费补做的，这一项不用结账；不是为空
 * @param requestedPersonnelNo 这一项顾客指定的技师；没指定为空
 */
public record WorkOrderTaskVO(String taskNo, String appointmentItemNo, long scopeRevision, String skuNo,
        String definitionVersionNo, BigDecimal qty, BigDecimal doneQty, BigDecimal voidedQty, String uom,
        String status, long bindingRevision, String assignmentState, String sourceState, boolean canStart,
        OffsetDateTime plannedStartAt, OffsetDateTime plannedEndAt, OffsetDateTime actualStartedAt,
        List<AppointmentAssignmentVO> assignments, WorkOrderTaskSnapshotVO taskSnapshot, List<WorkOrderStepVO> steps,
        List<WorkOrderParticipationVO> participations, List<String> availableActions, long taskRevision,
        @JsonInclude(JsonInclude.Include.NON_NULL) String aftersaleNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) String requestedPersonnelNo) {
    public WorkOrderTaskVO { assignments = List.copyOf(assignments); steps = List.copyOf(steps);
        participations = List.copyOf(participations); availableActions = List.copyOf(availableActions); }

    /** Pre-taskRevision shape for existing callers; the revision reads as 0. */
    public WorkOrderTaskVO(String taskNo, String appointmentItemNo, long scopeRevision, String skuNo,
            String definitionVersionNo, BigDecimal qty, BigDecimal doneQty, BigDecimal voidedQty, String uom,
            String status, long bindingRevision, String assignmentState, String sourceState, boolean canStart,
            OffsetDateTime plannedStartAt, OffsetDateTime plannedEndAt, OffsetDateTime actualStartedAt,
            List<AppointmentAssignmentVO> assignments, WorkOrderTaskSnapshotVO taskSnapshot,
            List<WorkOrderStepVO> steps, List<WorkOrderParticipationVO> participations,
            List<String> availableActions) {
        this(taskNo, appointmentItemNo, scopeRevision, skuNo, definitionVersionNo, qty, doneQty, voidedQty, uom,
                status, bindingRevision, assignmentState, sourceState, canStart, plannedStartAt, plannedEndAt,
                actualStartedAt, assignments, taskSnapshot, steps, participations, availableActions, 0L, null, null);
    }
}
