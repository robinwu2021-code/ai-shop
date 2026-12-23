package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Appointment protocol projection; resource evidence stays on trusted server links.
 *
 * @param availableActions 与 {@code booking} 里的相同
 * @param payment          预约挂着的门店订单（线上付）；没有时为空
 * @param booking          时间、项目、门店等，与清单每行的相同
 */
public record MyAppointmentDetailVO(AppointmentSummaryVO appointment, List<AppointmentPlanItemVO> items,
        List<AppointmentAssignmentVO> assignments, List<String> availableActions, AppointmentPaymentVO payment,
        @JsonInclude(JsonInclude.Include.NON_NULL) MyBookingVO booking) {
    public MyAppointmentDetailVO(AppointmentSummaryVO appointment, List<AppointmentPlanItemVO> items,
            List<AppointmentAssignmentVO> assignments, List<String> availableActions) {
        this(appointment, items, assignments, availableActions, null, null);
    }
}
