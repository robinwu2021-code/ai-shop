package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Appointment protocol projection; resource evidence stays on trusted server links.
 *
 * @param payment 预约挂着的门店订单（H5 线上付）：前台到店前就能看到是否已线上付；没有时为空
 */
public record AppointmentDetailVO(AppointmentSummaryVO appointment, List<AppointmentPlanItemVO> items,
        List<AppointmentAssignmentVO> assignments, List<String> availableActions,
        @JsonInclude(JsonInclude.Include.NON_NULL) String workOrderNo, AppointmentPaymentVO payment) {
    public AppointmentDetailVO(AppointmentSummaryVO appointment, List<AppointmentPlanItemVO> items,
            List<AppointmentAssignmentVO> assignments, List<String> availableActions) {
        this(appointment, items, assignments, availableActions, null, null);
    }

    public AppointmentDetailVO(AppointmentSummaryVO appointment, List<AppointmentPlanItemVO> items,
            List<AppointmentAssignmentVO> assignments, List<String> availableActions, String workOrderNo) {
        this(appointment, items, assignments, availableActions, workOrderNo, null);
    }
}
