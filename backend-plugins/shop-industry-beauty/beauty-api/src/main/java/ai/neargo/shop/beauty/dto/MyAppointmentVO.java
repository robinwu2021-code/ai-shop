package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Appointment protocol projection; resource evidence stays on trusted server links.
 *
 * @param payment 预约挂着的门店订单（线上付）；没有时为空
 */
public record MyAppointmentVO(String appointmentNo, long revision, String status, String operationNo, String
        operationState, @JsonInclude(JsonInclude.Include.ALWAYS) AppointmentPaymentVO payment) {
    public MyAppointmentVO(String appointmentNo, long revision, String status, String operationNo,
            String operationState) {
        this(appointmentNo, revision, status, operationNo, operationState, null);
    }

    public MyAppointmentVO withPayment(AppointmentPaymentVO value) {
        return new MyAppointmentVO(appointmentNo, revision, status, operationNo, operationState, value);
    }
}
