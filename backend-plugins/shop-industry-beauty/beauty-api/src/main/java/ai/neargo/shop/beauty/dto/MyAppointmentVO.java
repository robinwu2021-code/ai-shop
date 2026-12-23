package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Appointment protocol projection; resource evidence stays on trusted server links.
 *
 * @param payment     预约挂着的门店订单（线上付）；没有时为空
 * @param booking     时间、项目、门店等；只有清单带
 * @param failureCode {@code operationState} 是 REJECTED 时没约上的原因，明细码
 */
public record MyAppointmentVO(String appointmentNo, long revision, String status, String operationNo, String
        operationState, @JsonInclude(JsonInclude.Include.ALWAYS) AppointmentPaymentVO payment,
        @JsonInclude(JsonInclude.Include.NON_NULL) MyBookingVO booking,
        @JsonInclude(JsonInclude.Include.NON_NULL) String failureCode) {
    public MyAppointmentVO(String appointmentNo, long revision, String status, String operationNo,
            String operationState) {
        this(appointmentNo, revision, status, operationNo, operationState, null, null, null);
    }

    public MyAppointmentVO withPayment(AppointmentPaymentVO value) {
        return new MyAppointmentVO(appointmentNo, revision, status, operationNo, operationState, value, booking,
                failureCode);
    }
}
