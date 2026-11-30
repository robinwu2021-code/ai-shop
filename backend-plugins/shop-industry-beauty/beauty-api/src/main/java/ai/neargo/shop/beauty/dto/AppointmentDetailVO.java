package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Appointment protocol projection; resource evidence stays on trusted server links. */
public record AppointmentDetailVO(AppointmentSummaryVO appointment, List<AppointmentPlanItemVO> items,
        List<AppointmentAssignmentVO> assignments, List<String> availableActions,
        @JsonInclude(JsonInclude.Include.NON_NULL) String workOrderNo) {
    public AppointmentDetailVO(AppointmentSummaryVO appointment, List<AppointmentPlanItemVO> items,
            List<AppointmentAssignmentVO> assignments, List<String> availableActions) {
        this(appointment, items, assignments, availableActions, null);
    }
}
