package ai.neargo.shop.beauty.dto;

import java.util.List;

/**
 * Appointment protocol projection; resource evidence stays on trusted server links.
 *
 * @param payment 预约挂着的门店订单（线上付）；没有时为空
 */
public record MyAppointmentDetailVO(AppointmentSummaryVO appointment, List<AppointmentPlanItemVO> items,
        List<AppointmentAssignmentVO> assignments, List<String> availableActions, AppointmentPaymentVO payment) {
    public MyAppointmentDetailVO(AppointmentSummaryVO appointment, List<AppointmentPlanItemVO> items,
            List<AppointmentAssignmentVO> assignments, List<String> availableActions) {
        this(appointment, items, assignments, availableActions, null);
    }
}
